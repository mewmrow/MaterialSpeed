/* ==========================================================================
 * MaterialClient (CLI/TUI) — Multi-NIC Aggregated LAN Speedtest Client
 * Combines 2, 3, 4+ gigabit adapters simultaneously via explicit bind(local_ip)
 * to measure true aggregate bandwidth (e.g. 3 x 1 Gbps -> 2.85 Gbps).
 * ========================================================================== */

#ifndef _WIN32
#define _GNU_SOURCE
#endif

#include <ctype.h>
#include <errno.h>
#include <math.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#ifdef _WIN32
  #define WIN32_LEAN_AND_MEAN
  #include <winsock2.h>
  #include <ws2tcpip.h>
  #include <iphlpapi.h>
  #include <windows.h>
  typedef SOCKET ml_sock_t;
  #define ML_INVALID_SOCK INVALID_SOCKET
  #define ml_close(s) closesocket(s)
  #define ml_sleep_ms(ms) Sleep(ms)
#else
  #include <arpa/inet.h>
  #include <ifaddrs.h>
  #include <net/if.h>
  #include <netinet/in.h>
  #include <netinet/tcp.h>
  #include <pthread.h>
  #include <sys/select.h>
  #include <sys/socket.h>
  #include <sys/time.h>
  #include <unistd.h>
  typedef int ml_sock_t;
  #define ML_INVALID_SOCK (-1)
  #define ml_close(s) close(s)
  #define ml_sleep_ms(ms) usleep((useconds_t)(ms) * 1000)
#endif

#define ML_VERSION      "1.0.0"
#define ML_IO_CHUNK     (512 * 1024)
#define ML_SOCK_BUF     (2 * 1024 * 1024)
#define ML_MAX_LINKS    16
#define ML_MAX_STREAMS  16

typedef struct {
    char local_ip[64];
    char remote_ip[64];
    char name[64];
    int  port;
    volatile int64_t bytes;
    int64_t prev_bytes;
    double  live_mbps;
    double  dl_mbps;
    double  ul_mbps;
    double  ping_ms;
    double  jitter_ms;
    int     errors;
} ml_link_t;

typedef struct {
    ml_link_t *link;
    char       mode; /* 'D' or 'U' */
} ml_worker_arg_t;

static ml_link_t     g_links[ML_MAX_LINKS];
static int           g_link_count = 0;
static volatile int  g_phase_stop = 0;
static volatile int  g_abort = 0;
static uint8_t      *g_up_buf = NULL;
static int           g_port = 9000;
static int           g_streams = 4;
static int           g_duration = 10;

static uint64_t ml_now_us(void) {
#ifdef _WIN32
    static LARGE_INTEGER freq = {0};
    if (!freq.QuadPart) QueryPerformanceFrequency(&freq);
    LARGE_INTEGER now;
    QueryPerformanceCounter(&now);
    return (uint64_t)((now.QuadPart * 1000000ULL) / (uint64_t)freq.QuadPart);
#else
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000ULL + (uint64_t)(ts.tv_nsec / 1000ULL);
#endif
}

static void ml_add64(volatile int64_t *p, int64_t v) {
#ifdef _WIN32
    InterlockedAdd64(p, v);
#else
    __sync_fetch_and_add(p, v);
#endif
}

static void ml_strlcpy(char *d, const char *s, size_t n) {
    if (!n) return;
    if (!s) { d[0] = '\0'; return; }
    size_t l = strlen(s);
    if (l >= n) l = n - 1;
    memcpy(d, s, l);
    d[l] = '\0';
}

static ml_sock_t ml_connect_bound(const char *local_ip, const char *remote_ip, int port) {
    ml_sock_t s = socket(AF_INET, SOCK_STREAM, 0);
    if (s == ML_INVALID_SOCK) return ML_INVALID_SOCK;

    int one = 1, bsz = ML_SOCK_BUF;
    setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof(one));
    setsockopt(s, SOL_SOCKET, SO_SNDBUF, (const char *)&bsz, sizeof(bsz));
    setsockopt(s, SOL_SOCKET, SO_RCVBUF, (const char *)&bsz, sizeof(bsz));
#ifdef _WIN32
    DWORD tv = 5000;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, (const char *)&tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, (const char *)&tv, sizeof(tv));
#else
    struct timeval tv; tv.tv_sec = 5; tv.tv_usec = 0;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
#endif

    if (local_ip && local_ip[0] && strcmp(local_ip, "0.0.0.0") != 0) {
        struct sockaddr_in la;
        memset(&la, 0, sizeof(la));
        la.sin_family = AF_INET;
        la.sin_port = 0;
        if (inet_pton(AF_INET, local_ip, &la.sin_addr) == 1) {
            if (bind(s, (struct sockaddr *)&la, sizeof(la)) != 0) {
                ml_close(s);
                return ML_INVALID_SOCK;
            }
        }
    }

    struct sockaddr_in ra;
    memset(&ra, 0, sizeof(ra));
    ra.sin_family = AF_INET;
    ra.sin_port = htons((uint16_t)port);
    if (inet_pton(AF_INET, remote_ip, &ra.sin_addr) != 1) {
        ml_close(s);
        return ML_INVALID_SOCK;
    }

    if (connect(s, (struct sockaddr *)&ra, sizeof(ra)) != 0) {
        ml_close(s);
        return ML_INVALID_SOCK;
    }
    return s;
}

static int ml_discover_on_nic(const char *local_ip, int port, char *out_host_ip, size_t sz, char *out_name, size_t nsz) {
    ml_sock_t us = socket(AF_INET, SOCK_DGRAM, 0);
    if (us == ML_INVALID_SOCK) return 0;
    int one = 1;
    setsockopt(us, SOL_SOCKET, SO_BROADCAST, (const char *)&one, sizeof(one));

    struct sockaddr_in la;
    memset(&la, 0, sizeof(la));
    la.sin_family = AF_INET;
    la.sin_port = 0;
    if (inet_pton(AF_INET, local_ip, &la.sin_addr) != 1 || bind(us, (struct sockaddr *)&la, sizeof(la)) != 0) {
        ml_close(us); return 0;
    }

    struct sockaddr_in dst;
    memset(&dst, 0, sizeof(dst));
    dst.sin_family = AF_INET;
    dst.sin_port = htons((uint16_t)port);
    dst.sin_addr.s_addr = htonl(INADDR_BROADCAST);

    const char *msg = "ML_DISCOVER";
    sendto(us, msg, (int)strlen(msg), 0, (struct sockaddr *)&dst, sizeof(dst));

    fd_set rfds;
    FD_ZERO(&rfds);
    FD_SET(us, &rfds);
    struct timeval tv; tv.tv_sec = 0; tv.tv_usec = 600000;
    int ok = 0;
    if (select((int)us + 1, &rfds, NULL, NULL, &tv) > 0) {
        char buf[128];
        struct sockaddr_in from;
        socklen_t flen = sizeof(from);
        int n = (int)recvfrom(us, buf, sizeof(buf) - 1, 0, (struct sockaddr *)&from, &flen);
        if (n > 0) {
            buf[n] = '\0';
            if (strncmp(buf, "ML_HOST|", 8) == 0) {
                inet_ntop(AF_INET, &from.sin_addr, out_host_ip, (socklen_t)sz);
                char *sep = strchr(buf + 8, '|');
                if (sep) *sep = '\0';
                ml_strlcpy(out_name, buf + 8, nsz);
                ok = 1;
            }
        }
    }
    ml_close(us);
    return ok;
}

static void ml_auto_discover(void) {
    printf("  Scanning all local adapters for MaterialHost on port %d...\n", g_port);
    char nics_ip[ML_MAX_LINKS][64];
    char nics_name[ML_MAX_LINKS][64];
    int count = 0;

#ifdef _WIN32
    ULONG sz = 16384;
    PIP_ADAPTER_ADDRESSES addrs = (PIP_ADAPTER_ADDRESSES)malloc(sz);
    if (addrs) {
        if (GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER, NULL, addrs, &sz) == ERROR_BUFFER_OVERFLOW) {
            free(addrs); addrs = (PIP_ADAPTER_ADDRESSES)malloc(sz);
        }
        if (addrs && GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER, NULL, addrs, &sz) == NO_ERROR) {
            for (PIP_ADAPTER_ADDRESSES a = addrs; a && count < ML_MAX_LINKS; a = a->Next) {
                if (a->OperStatus != IfOperStatusUp || a->IfType == IF_TYPE_SOFTWARE_LOOPBACK) continue;
                char fn[64] = {0};
                if (a->FriendlyName) WideCharToMultiByte(CP_UTF8, 0, a->FriendlyName, -1, fn, sizeof(fn) - 1, NULL, NULL);
                for (PIP_ADAPTER_UNICAST_ADDRESS u = a->FirstUnicastAddress; u && count < ML_MAX_LINKS; u = u->Next) {
                    if (!u->Address.lpSockaddr || u->Address.lpSockaddr->sa_family != AF_INET) continue;
                    char ip[64];
                    if (inet_ntop(AF_INET, &((struct sockaddr_in *)u->Address.lpSockaddr)->sin_addr, ip, sizeof(ip))) {
                        if (strncmp(ip, "169.254.", 8) == 0) continue;
                        ml_strlcpy(nics_ip[count], ip, 64);
                        ml_strlcpy(nics_name[count], fn[0] ? fn : "NIC", 64);
                        count++;
                    }
                }
            }
        }
        free(addrs);
    }
#else
    struct ifaddrs *ifaddr = NULL;
    if (getifaddrs(&ifaddr) == 0) {
        for (struct ifaddrs *ifa = ifaddr; ifa && count < ML_MAX_LINKS; ifa = ifa->ifa_next) {
            if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) continue;
            if (!(ifa->ifa_flags & IFF_UP) || (ifa->ifa_flags & IFF_LOOPBACK)) continue;
            char ip[64];
            if (inet_ntop(AF_INET, &((struct sockaddr_in *)ifa->ifa_addr)->sin_addr, ip, sizeof(ip))) {
                if (strncmp(ip, "169.254.", 8) == 0) continue;
                ml_strlcpy(nics_ip[count], ip, 64);
                ml_strlcpy(nics_name[count], ifa->ifa_name, 64);
                count++;
            }
        }
        freeifaddrs(ifaddr);
    }
#endif

    for (int i = 0; i < count && g_link_count < ML_MAX_LINKS; i++) {
        char host_ip[64] = {0}, host_name[64] = {0};
        if (ml_discover_on_nic(nics_ip[i], g_port, host_ip, sizeof(host_ip), host_name, sizeof(host_name))) {
            ml_link_t *L = &g_links[g_link_count++];
            memset(L, 0, sizeof(*L));
            ml_strlcpy(L->local_ip, nics_ip[i], sizeof(L->local_ip));
            ml_strlcpy(L->remote_ip, host_ip, sizeof(L->remote_ip));
            ml_strlcpy(L->name, nics_name[i], sizeof(L->name));
            L->port = g_port;
            printf("    + Found %s (%s) via %s (%s)\n", host_ip, host_name, L->local_ip, L->name);
        }
    }
}

static void ml_run_ping(void) {
    printf("\n\033[1;36m[1/3] Ping & Jitter\033[0m\n");
    for (int i = 0; i < g_link_count; i++) {
        ml_link_t *L = &g_links[i];
        ml_sock_t s = ml_connect_bound(L->local_ip, L->remote_ip, L->port);
        if (s == ML_INVALID_SOCK) {
            L->errors++;
            printf("  Link %d (%s -> %s): CONNECT FAILED\n", i + 1, L->local_ip, L->remote_ip);
            continue;
        }
        uint8_t cmd = 'P';
        send(s, (const char *)&cmd, 1, 0);

        double samples[16];
        int sc = 0;
        for (int k = 0; k < 18 && !g_abort; k++) {
            uint64_t t0 = ml_now_us();
            uint8_t out[8], in[8];
            memcpy(out, &t0, 8);
            if (send(s, (const char *)out, 8, 0) != 8) break;
            int got = 0;
            while (got < 8) {
                int n = (int)recv(s, (char *)(in + got), 8 - got, 0);
                if (n <= 0) break;
                got += n;
            }
            if (got != 8) break;
            double ms = (double)(ml_now_us() - t0) / 1000.0;
            if (k >= 2 && sc < 16) samples[sc++] = ms;
            ml_sleep_ms(15);
        }
        ml_close(s);

        if (sc > 0) {
            double sum = 0, jsum = 0;
            for (int k = 0; k < sc; k++) {
                sum += samples[k];
                if (k > 0) jsum += fabs(samples[k] - samples[k - 1]);
            }
            L->ping_ms = sum / sc;
            L->jitter_ms = sc > 1 ? jsum / (sc - 1) : 0.0;
            printf("  Link %d %-15s -> %-15s : %6.2f ms (jitter %.2f ms)\n",
                   i + 1, L->local_ip, L->remote_ip, L->ping_ms, L->jitter_ms);
        }
    }
}

static void ml_worker_impl(ml_worker_arg_t *arg) {
    ml_link_t *L = arg->link;
    char mode = arg->mode;
    free(arg);

    uint8_t *rxbuf = (mode == 'D') ? (uint8_t *)malloc(ML_IO_CHUNK) : NULL;
    while (!g_phase_stop && !g_abort) {
        ml_sock_t s = ml_connect_bound(L->local_ip, L->remote_ip, L->port);
        if (s == ML_INVALID_SOCK) {
            L->errors++;
            ml_sleep_ms(200);
            continue;
        }
        uint8_t cmd = (uint8_t)mode;
        if (send(s, (const char *)&cmd, 1, 0) != 1) { ml_close(s); continue; }

        int64_t pending = 0;
        if (mode == 'D') {
            while (!g_phase_stop && !g_abort) {
#ifdef _WIN32
                int n = recv(s, (char *)rxbuf, ML_IO_CHUNK, 0);
                if (n <= 0) break;
#else
                ssize_t n = recv(s, rxbuf, ML_IO_CHUNK, 0);
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) break;
#endif
                pending += (int64_t)n;
                if (pending >= 1024 * 1024) { ml_add64(&L->bytes, pending); pending = 0; }
            }
        } else {
            size_t off = 0;
            while (!g_phase_stop && !g_abort) {
                if (off + ML_IO_CHUNK > 4 * 1024 * 1024) off = 0;
#ifdef _WIN32
                int n = send(s, (const char *)(g_up_buf + off), ML_IO_CHUNK, 0);
                if (n <= 0) break;
#else
                ssize_t n = send(s, g_up_buf + off, ML_IO_CHUNK, MSG_NOSIGNAL);
                if (n < 0 && errno == EINTR) continue;
                if (n <= 0) break;
#endif
                off += (size_t)n;
                pending += (int64_t)n;
                if (pending >= 1024 * 1024) { ml_add64(&L->bytes, pending); pending = 0; }
            }
        }
        if (pending > 0) ml_add64(&L->bytes, pending);
        ml_close(s);
    }
    if (rxbuf) free(rxbuf);
}

#ifdef _WIN32
static DWORD WINAPI ml_worker_thread(LPVOID p) { ml_worker_impl((ml_worker_arg_t *)p); return 0; }
#else
static void *ml_worker_thread(void *p) { ml_worker_impl((ml_worker_arg_t *)p); return NULL; }
#endif

static void ml_run_phase(char mode, const char *label) {
    printf("\n\033[1;35m%s (%d links x %d streams, %ds)\033[0m\n", label, g_link_count, g_streams, g_duration);
    g_phase_stop = 0;
    for (int i = 0; i < g_link_count; i++) {
        g_links[i].bytes = 0;
        g_links[i].prev_bytes = 0;
        g_links[i].live_mbps = 0;
    }

    int total_th = g_link_count * g_streams;
#ifdef _WIN32
    HANDLE *threads = (HANDLE *)calloc((size_t)total_th, sizeof(HANDLE));
#else
    pthread_t *threads = (pthread_t *)calloc((size_t)total_th, sizeof(pthread_t));
#endif
    int ti = 0;
    for (int i = 0; i < g_link_count; i++) {
        for (int s = 0; s < g_streams; s++) {
            ml_worker_arg_t *arg = (ml_worker_arg_t *)malloc(sizeof(ml_worker_arg_t));
            arg->link = &g_links[i];
            arg->mode = mode;
#ifdef _WIN32
            threads[ti++] = CreateThread(NULL, 0, ml_worker_thread, arg, 0, NULL);
#else
            pthread_create(&threads[ti++], NULL, ml_worker_thread, arg);
#endif
        }
    }

    uint64_t t_start = ml_now_us();
    for (int sec = 1; sec <= g_duration && !g_abort; sec++) {
        ml_sleep_ms(1000);
        double total_mbps = 0.0;
        printf("  [%02ds] ", sec);
        for (int i = 0; i < g_link_count; i++) {
            int64_t cur = g_links[i].bytes;
            int64_t delta = cur - g_links[i].prev_bytes;
            g_links[i].prev_bytes = cur;
            double mbps = ((double)delta * 8.0) / 1e6;
            g_links[i].live_mbps = mbps;
            total_mbps += mbps;
            printf("L%d:%6.0f  ", i + 1, mbps);
        }
        printf("| \033[1;32mTOTAL: %7.1f Mbps (%.2f Gbps)\033[0m\n", total_mbps, total_mbps / 1000.0);
        fflush(stdout);
    }

    g_phase_stop = 1;
    double elapsed = (double)(ml_now_us() - t_start) / 1e6;
    if (elapsed < 0.1) elapsed = 0.1;

    for (int i = 0; i < ti; i++) {
#ifdef _WIN32
        if (threads[i]) { WaitForSingleObject(threads[i], 1500); CloseHandle(threads[i]); }
#else
        pthread_join(threads[i], NULL);
#endif
    }
    free(threads);

    double sum = 0;
    for (int i = 0; i < g_link_count; i++) {
        double avg = ((double)g_links[i].bytes * 8.0) / (elapsed * 1e6);
        if (mode == 'D') g_links[i].dl_mbps = avg; else g_links[i].ul_mbps = avg;
        sum += avg;
    }
    printf("  AVG   -> \033[1;36m%.1f Mbps (%.2f Gbps)\033[0m\n", sum, sum / 1000.0);
}

static void on_sig(int sig) { (void)sig; g_abort = 1; g_phase_stop = 1; }

static void usage(const char *p) {
    printf(
        "MaterialClient v%s — Multi-NIC Aggregated LAN Speedtest Client\n"
        "Usage: %s [options]\n"
        "  --link <local_ip>=<host_ip>   Add adapter pair (repeatable for 2, 3, 4+ NICs!)\n"
        "  --target <host_ip>            Add target using OS default route (repeatable)\n"
        "  -p, --port <port>             Host port (default: 9000)\n"
        "  -s, --streams <n>             Streams per adapter (default: 4)\n"
        "  -d, --duration <sec>          Seconds per phase (default: 10)\n"
        "  (If no --link/--target given, auto-discovers MaterialHost on all local NICs!)\n\n"
        "Example (3 x 1 Gbps adapters -> 3 Gbps):\n"
        "  %s --link 10.0.1.2=10.0.1.1 --link 10.0.2.2=10.0.2.1 --link 10.0.3.2=10.0.3.1\n",
        ML_VERSION, p, p);
}

int main(int argc, char **argv) {
#ifdef _WIN32
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) return 1;
    HANDLE hOut = GetStdHandle(STD_OUTPUT_HANDLE);
    DWORD mode = 0;
    if (GetConsoleMode(hOut, &mode)) SetConsoleMode(hOut, mode | 0x0004);
#else
    signal(SIGPIPE, SIG_IGN);
#endif
    signal(SIGINT, on_sig);
    signal(SIGTERM, on_sig);

    for (int i = 1; i < argc; i++) {
        if ((strcmp(argv[i], "-p") == 0 || strcmp(argv[i], "--port") == 0) && i + 1 < argc) {
            g_port = atoi(argv[++i]);
        } else if ((strcmp(argv[i], "-s") == 0 || strcmp(argv[i], "--streams") == 0) && i + 1 < argc) {
            g_streams = atoi(argv[++i]);
            if (g_streams < 1) g_streams = 1;
            if (g_streams > ML_MAX_STREAMS) g_streams = ML_MAX_STREAMS;
        } else if ((strcmp(argv[i], "-d") == 0 || strcmp(argv[i], "--duration") == 0) && i + 1 < argc) {
            g_duration = atoi(argv[++i]);
            if (g_duration < 2) g_duration = 2;
        } else if (strcmp(argv[i], "--link") == 0 && i + 1 < argc && g_link_count < ML_MAX_LINKS) {
            const char *spec = argv[++i];
            const char *eq = strchr(spec, '=');
            ml_link_t *L = &g_links[g_link_count++];
            memset(L, 0, sizeof(*L));
            if (eq) {
                size_t ll = (size_t)(eq - spec);
                if (ll >= sizeof(L->local_ip)) ll = sizeof(L->local_ip) - 1;
                memcpy(L->local_ip, spec, ll);
                ml_strlcpy(L->remote_ip, eq + 1, sizeof(L->remote_ip));
            } else {
                ml_strlcpy(L->local_ip, "0.0.0.0", sizeof(L->local_ip));
                ml_strlcpy(L->remote_ip, spec, sizeof(L->remote_ip));
            }
            L->port = g_port;
            snprintf(L->name, sizeof(L->name), "NIC%d", g_link_count);
        } else if ((strcmp(argv[i], "--target") == 0 || strcmp(argv[i], "-t") == 0) && i + 1 < argc && g_link_count < ML_MAX_LINKS) {
            ml_link_t *L = &g_links[g_link_count++];
            memset(L, 0, sizeof(*L));
            ml_strlcpy(L->local_ip, "0.0.0.0", sizeof(L->local_ip));
            ml_strlcpy(L->remote_ip, argv[++i], sizeof(L->remote_ip));
            L->port = g_port;
            snprintf(L->name, sizeof(L->name), "Target%d", g_link_count);
        } else if (strcmp(argv[i], "-h") == 0 || strcmp(argv[i], "--help") == 0) {
            usage(argv[0]);
            return 0;
        }
    }

    for (int i = 0; i < g_link_count; i++) g_links[i].port = g_port;

    printf("\033[1;35m=== MaterialClient v%s (Multi-NIC Aggregator) ===\033[0m\n", ML_VERSION);
    if (g_link_count == 0) {
        ml_auto_discover();
    }
    if (g_link_count == 0) {
        printf("  No MaterialHost found via broadcast.\n");
        printf("  Tip: start materialhost on the host PC, or pass --link <local_ip>=<host_ip>\n");
        return 1;
    }

    g_up_buf = (uint8_t *)malloc(4 * 1024 * 1024);
    uint64_t x = 0x9E3779B97F4A7C15ULL ^ (uint64_t)time(NULL);
    for (size_t i = 0; i < 4 * 1024 * 1024; i += 8) {
        x ^= x >> 12; x ^= x << 25; x ^= x >> 27;
        uint64_t v = x * 0x2545F4914F6CDD1DULL;
        memcpy(g_up_buf + i, &v, 8);
    }

    ml_run_ping();
    if (!g_abort) ml_run_phase('D', "[2/3] Download (Host -> Client)");
    if (!g_abort) ml_run_phase('U', "[3/3] Upload (Client -> Host)");

    double tot_dl = 0, tot_ul = 0;
    printf("\n\033[1;35m==================== SUMMARY ====================\033[0m\n");
    for (int i = 0; i < g_link_count; i++) {
        ml_link_t *L = &g_links[i];
        tot_dl += L->dl_mbps;
        tot_ul += L->ul_mbps;
        printf("  Link %d (%-14s -> %-14s)  DL %7.1f  UL %7.1f Mbps  Ping %5.2f ms\n",
               i + 1, L->local_ip, L->remote_ip, L->dl_mbps, L->ul_mbps, L->ping_ms);
    }
    printf("  -------------------------------------------------\n");
    printf("  \033[1;32mCOMBINED (%d links):  DL %7.1f Mbps (%.2f Gbps)  |  UL %7.1f Mbps (%.2f Gbps)\033[0m\n",
           g_link_count, tot_dl, tot_dl / 1000.0, tot_ul, tot_ul / 1000.0);

    free(g_up_buf);
#ifdef _WIN32
    WSACleanup();
#endif
    return 0;
}
