/* ==========================================================================
 * MaterialHost — Ultra-Fast Multi-NIC Raw TCP Speedtest Host (CLI / TUI)
 * Protocol v1 (TCP + UDP Discovery on port 9000):
 *   TCP 1-byte cmd: 'P' = 8-byte ping echo | 'D' = blast random TX | 'U' = drain RX
 *   UDP discovery : "ML_DISCOVER" -> replies "ML_HOST|<hostname>|<port>"
 * ========================================================================== */

#ifndef _WIN32
#define _GNU_SOURCE
#endif

#include <ctype.h>
#include <errno.h>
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
  #include <conio.h>
  typedef SOCKET ml_sock_t;
  #define ML_INVALID_SOCK INVALID_SOCKET
  #define ml_close(s) closesocket(s)
  #define ml_sleep_ms(ms) Sleep(ms)
  typedef CRITICAL_SECTION ml_mutex_t;
  #define ml_mutex_init(m) InitializeCriticalSection(m)
  #define ml_mutex_lock(m) EnterCriticalSection(m)
  #define ml_mutex_unlock(m) LeaveCriticalSection(m)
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
  #include <termios.h>
  #include <unistd.h>
  typedef int ml_sock_t;
  #define ML_INVALID_SOCK (-1)
  #define ml_close(s) close(s)
  #define ml_sleep_ms(ms) usleep((useconds_t)(ms) * 1000)
  typedef pthread_mutex_t ml_mutex_t;
  #define ml_mutex_init(m) pthread_mutex_init((m), NULL)
  #define ml_mutex_lock(m) pthread_mutex_lock(m)
  #define ml_mutex_unlock(m) pthread_mutex_unlock(m)
#endif

#define ML_VERSION       "1.0.0"
#define ML_RAND_SIZE     (4 * 1024 * 1024)
#define ML_IO_CHUNK      (512 * 1024)
#define ML_SOCK_BUF      (2 * 1024 * 1024)
#define ML_FLUSH_BYTES   (4 * 1024 * 1024)
#define ML_MAX_NICS      16

typedef struct {
    char ip[64];
    char name[64];
    volatile int64_t tx_bytes;
    volatile int64_t rx_bytes;
    int64_t prev_tx;
    int64_t prev_rx;
    double  tx_mbps;
    double  rx_mbps;
} ml_nic_stat_t;

typedef struct {
    ml_sock_t sock;
    char      local_ip[64];
    char      remote_ip[64];
} ml_client_t;

static ml_mutex_t    g_lock;
static uint8_t      *g_rand_buf = NULL;
static volatile int  g_stop = 0;
static volatile int  g_port = 9000;
static volatile int  g_restart = 0;
static volatile int  g_active = 0;
static volatile int64_t g_total_tx = 0;
static volatile int64_t g_total_rx = 0;
static double        g_total_tx_mbps = 0.0;
static double        g_total_rx_mbps = 0.0;
static char          g_hostname[64] = "Host";
static int           g_tui = 1;
static ml_nic_stat_t g_nics[ML_MAX_NICS];
static int           g_nic_count = 0;

static uint64_t ml_now_ms(void) {
#ifdef _WIN32
    return (uint64_t)GetTickCount64();
#else
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000ULL + (uint64_t)(ts.tv_nsec / 1000000ULL);
#endif
}

static void ml_add64(volatile int64_t *ptr, int64_t v) {
#ifdef _WIN32
    InterlockedAdd64(ptr, v);
#else
    __sync_fetch_and_add(ptr, v);
#endif
}

static int ml_inc(volatile int *p) {
#ifdef _WIN32
    return (int)InterlockedIncrement((volatile LONG *)p);
#else
    return __sync_add_and_fetch(p, 1);
#endif
}

static int ml_dec(volatile int *p) {
#ifdef _WIN32
    return (int)InterlockedDecrement((volatile LONG *)p);
#else
    return __sync_sub_and_fetch(p, 1);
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

static void ml_init_rand(void) {
    g_rand_buf = (uint8_t *)malloc(ML_RAND_SIZE);
    if (!g_rand_buf) exit(1);
    uint64_t x = 0x9E3779B97F4A7C15ULL ^ (uint64_t)time(NULL);
    for (size_t i = 0; i < ML_RAND_SIZE; i += 8) {
        x ^= x >> 12; x ^= x << 25; x ^= x >> 27;
        uint64_t v = x * 0x2545F4914F6CDD1DULL;
        memcpy(g_rand_buf + i, &v, 8);
    }
}

static int ml_find_or_add_nic(const char *ip, const char *name) {
    for (int i = 0; i < g_nic_count; i++) {
        if (strcmp(g_nics[i].ip, ip) == 0) return i;
    }
    if (g_nic_count >= ML_MAX_NICS) return -1;
    int idx = g_nic_count++;
    memset(&g_nics[idx], 0, sizeof(g_nics[idx]));
    ml_strlcpy(g_nics[idx].ip, ip, sizeof(g_nics[idx].ip));
    ml_strlcpy(g_nics[idx].name, name && name[0] ? name : "NIC", sizeof(g_nics[idx].name));
    return idx;
}

static void ml_scan_nics(void) {
    ml_mutex_lock(&g_lock);
#ifdef _WIN32
    ULONG sz = 16384;
    PIP_ADAPTER_ADDRESSES addrs = (PIP_ADAPTER_ADDRESSES)malloc(sz);
    if (addrs) {
        if (GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER, NULL, addrs, &sz) == ERROR_BUFFER_OVERFLOW) {
            free(addrs);
            addrs = (PIP_ADAPTER_ADDRESSES)malloc(sz);
        }
        if (addrs && GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST | GAA_FLAG_SKIP_DNS_SERVER, NULL, addrs, &sz) == NO_ERROR) {
            for (PIP_ADAPTER_ADDRESSES a = addrs; a; a = a->Next) {
                if (a->OperStatus != IfOperStatusUp) continue;
                if (a->IfType == IF_TYPE_SOFTWARE_LOOPBACK) continue;
                char fname[64] = {0};
                if (a->FriendlyName) {
                    WideCharToMultiByte(CP_UTF8, 0, a->FriendlyName, -1, fname, sizeof(fname) - 1, NULL, NULL);
                }
                for (PIP_ADAPTER_UNICAST_ADDRESS u = a->FirstUnicastAddress; u; u = u->Next) {
                    if (!u->Address.lpSockaddr || u->Address.lpSockaddr->sa_family != AF_INET) continue;
                    struct sockaddr_in *sin = (struct sockaddr_in *)u->Address.lpSockaddr;
                    char ip[64];
                    if (inet_ntop(AF_INET, &sin->sin_addr, ip, sizeof(ip))) {
                        if (strncmp(ip, "169.254.", 8) == 0) continue;
                        ml_find_or_add_nic(ip, fname[0] ? fname : "Ethernet");
                    }
                }
            }
        }
        free(addrs);
    }
#else
    struct ifaddrs *ifaddr = NULL;
    if (getifaddrs(&ifaddr) == 0) {
        for (struct ifaddrs *ifa = ifaddr; ifa; ifa = ifa->ifa_next) {
            if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) continue;
            if (!(ifa->ifa_flags & IFF_UP) || (ifa->ifa_flags & IFF_LOOPBACK)) continue;
            char ip[64];
            struct sockaddr_in *sin = (struct sockaddr_in *)ifa->ifa_addr;
            if (inet_ntop(AF_INET, &sin->sin_addr, ip, sizeof(ip))) {
                if (strncmp(ip, "169.254.", 8) == 0) continue;
                ml_find_or_add_nic(ip, ifa->ifa_name);
            }
        }
        freeifaddrs(ifaddr);
    }
#endif
    ml_find_or_add_nic("127.0.0.1", "Loopback");
    ml_mutex_unlock(&g_lock);
}

static int ml_send_chunk(ml_sock_t s, const uint8_t *buf, size_t len) {
    size_t rem = len;
    const uint8_t *p = buf;
    while (rem > 0 && !g_stop) {
#ifdef _WIN32
        int n = send(s, (const char *)p, (int)rem, 0);
        if (n <= 0) return -1;
#else
        ssize_t n = send(s, p, rem, MSG_NOSIGNAL);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
#endif
        p += n;
        rem -= (size_t)n;
    }
    return rem == 0 ? 0 : -1;
}

static int ml_recv_exact(ml_sock_t s, uint8_t *buf, size_t len) {
    size_t got = 0;
    while (got < len && !g_stop) {
#ifdef _WIN32
        int n = recv(s, (char *)(buf + got), (int)(len - got), 0);
        if (n <= 0) return -1;
#else
        ssize_t n = recv(s, buf + got, len - got, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
#endif
        got += (size_t)n;
    }
    return got == len ? 0 : -1;
}

static void ml_handle_client(ml_client_t *c) {
    ml_inc(&g_active);
    ml_sock_t s = c->sock;
    int one = 1, bsz = ML_SOCK_BUF;
    setsockopt(s, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof(one));
    setsockopt(s, SOL_SOCKET, SO_SNDBUF, (const char *)&bsz, sizeof(bsz));
    setsockopt(s, SOL_SOCKET, SO_RCVBUF, (const char *)&bsz, sizeof(bsz));
#ifdef _WIN32
    DWORD tv = 15000;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, (const char *)&tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, (const char *)&tv, sizeof(tv));
#else
    struct timeval tv; tv.tv_sec = 15; tv.tv_usec = 0;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
#endif

    ml_mutex_lock(&g_lock);
    int nic_idx = ml_find_or_add_nic(c->local_ip, "Link");
    ml_mutex_unlock(&g_lock);

    uint8_t cmd = 0;
    if (ml_recv_exact(s, &cmd, 1) == 0) {
        if (cmd == 'P') {
            uint8_t ping_buf[8];
            while (!g_stop && ml_recv_exact(s, ping_buf, 8) == 0) {
                if (ml_send_chunk(s, ping_buf, 8) != 0) break;
            }
        } else if (cmd == 'D') {
            size_t off = 0;
            int64_t pending = 0;
            while (!g_stop) {
                if (off + ML_IO_CHUNK > ML_RAND_SIZE) off = 0;
                if (ml_send_chunk(s, g_rand_buf + off, ML_IO_CHUNK) != 0) break;
                off += ML_IO_CHUNK;
                pending += ML_IO_CHUNK;
                if (pending >= ML_FLUSH_BYTES) {
                    ml_add64(&g_total_tx, pending);
                    if (nic_idx >= 0) ml_add64(&g_nics[nic_idx].tx_bytes, pending);
                    pending = 0;
                }
            }
            if (pending > 0) {
                ml_add64(&g_total_tx, pending);
                if (nic_idx >= 0) ml_add64(&g_nics[nic_idx].tx_bytes, pending);
            }
        } else if (cmd == 'U') {
            uint8_t *dbuf = (uint8_t *)malloc(ML_IO_CHUNK);
            if (dbuf) {
                int64_t pending = 0;
                while (!g_stop) {
#ifdef _WIN32
                    int n = recv(s, (char *)dbuf, ML_IO_CHUNK, 0);
                    if (n <= 0) break;
#else
                    ssize_t n = recv(s, dbuf, ML_IO_CHUNK, 0);
                    if (n < 0 && errno == EINTR) continue;
                    if (n <= 0) break;
#endif
                    pending += (int64_t)n;
                    if (pending >= ML_FLUSH_BYTES) {
                        ml_add64(&g_total_rx, pending);
                        if (nic_idx >= 0) ml_add64(&g_nics[nic_idx].rx_bytes, pending);
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    ml_add64(&g_total_rx, pending);
                    if (nic_idx >= 0) ml_add64(&g_nics[nic_idx].rx_bytes, pending);
                }
                free(dbuf);
            }
        }
    }

    ml_close(s);
    free(c);
    ml_dec(&g_active);
}

#ifdef _WIN32
static DWORD WINAPI ml_client_thread(LPVOID arg) { ml_handle_client((ml_client_t *)arg); return 0; }
#else
static void *ml_client_thread(void *arg) { ml_handle_client((ml_client_t *)arg); return NULL; }
#endif

/* ---------- UDP BROADCAST DISCOVERY RESPONDER ---------- */
#ifdef _WIN32
static DWORD WINAPI ml_udp_thread(LPVOID unused) { (void)unused;
#else
static void *ml_udp_thread(void *unused) { (void)unused;
#endif
    ml_sock_t us = ML_INVALID_SOCK;
    int bound_port = -1;
    while (!g_stop) {
        int want_port = g_port;
        if (us == ML_INVALID_SOCK || bound_port != want_port) {
            if (us != ML_INVALID_SOCK) { ml_close(us); us = ML_INVALID_SOCK; }
            us = socket(AF_INET, SOCK_DGRAM, 0);
            if (us == ML_INVALID_SOCK) { ml_sleep_ms(500); continue; }
            int one = 1;
            setsockopt(us, SOL_SOCKET, SO_REUSEADDR, (const char *)&one, sizeof(one));
            setsockopt(us, SOL_SOCKET, SO_BROADCAST, (const char *)&one, sizeof(one));
            struct sockaddr_in a;
            memset(&a, 0, sizeof(a));
            a.sin_family = AF_INET;
            a.sin_port = htons((uint16_t)want_port);
            a.sin_addr.s_addr = htonl(INADDR_ANY);
            if (bind(us, (struct sockaddr *)&a, sizeof(a)) != 0) {
                ml_close(us); us = ML_INVALID_SOCK;
                ml_sleep_ms(500); continue;
            }
            bound_port = want_port;
        }
        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(us, &rfds);
        struct timeval tv; tv.tv_sec = 0; tv.tv_usec = 250000;
        if (select((int)us + 1, &rfds, NULL, NULL, &tv) <= 0) continue;

        char buf[128];
        struct sockaddr_in from;
        socklen_t flen = sizeof(from);
        int n = (int)recvfrom(us, buf, sizeof(buf) - 1, 0, (struct sockaddr *)&from, &flen);
        if (n > 0) {
            buf[n] = '\0';
            if (strncmp(buf, "ML_DISCOVER", 11) == 0) {
                char reply[128];
                int rlen = snprintf(reply, sizeof(reply), "ML_HOST|%s|%d", g_hostname, bound_port);
                sendto(us, reply, rlen, 0, (struct sockaddr *)&from, flen);
            }
        }
    }
    if (us != ML_INVALID_SOCK) ml_close(us);
    return 0;
}

/* ---------- TCP ACCEPT LOOP ---------- */
#ifdef _WIN32
static DWORD WINAPI ml_accept_thread(LPVOID unused) { (void)unused;
#else
static void *ml_accept_thread(void *unused) { (void)unused;
#endif
    ml_sock_t ls = ML_INVALID_SOCK;
    while (!g_stop) {
        if (g_restart || ls == ML_INVALID_SOCK) {
            g_restart = 0;
            if (ls != ML_INVALID_SOCK) { ml_close(ls); ls = ML_INVALID_SOCK; }
            ls = socket(AF_INET, SOCK_STREAM, 0);
            if (ls == ML_INVALID_SOCK) { ml_sleep_ms(500); continue; }
            int one = 1;
            setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, (const char *)&one, sizeof(one));
            struct sockaddr_in a;
            memset(&a, 0, sizeof(a));
            a.sin_family = AF_INET;
            a.sin_port = htons((uint16_t)g_port);
            a.sin_addr.s_addr = htonl(INADDR_ANY);
            if (bind(ls, (struct sockaddr *)&a, sizeof(a)) != 0 || listen(ls, 256) != 0) {
                ml_close(ls); ls = ML_INVALID_SOCK;
                if (!g_tui) fprintf(stderr, "Failed to bind 0.0.0.0:%d\n", g_port);
                ml_sleep_ms(1000); continue;
            }
        }

        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(ls, &rfds);
        struct timeval tv; tv.tv_sec = 0; tv.tv_usec = 200000;
        if (select((int)ls + 1, &rfds, NULL, NULL, &tv) <= 0) continue;

        struct sockaddr_in caddr;
        socklen_t clen = sizeof(caddr);
        ml_sock_t cs = accept(ls, (struct sockaddr *)&caddr, &clen);
        if (cs == ML_INVALID_SOCK) continue;

        ml_client_t *cl = (ml_client_t *)calloc(1, sizeof(ml_client_t));
        if (!cl) { ml_close(cs); continue; }
        cl->sock = cs;
        inet_ntop(AF_INET, &caddr.sin_addr, cl->remote_ip, sizeof(cl->remote_ip));

        struct sockaddr_in laddr;
        socklen_t llen = sizeof(laddr);
        if (getsockname(cs, (struct sockaddr *)&laddr, &llen) == 0) {
            inet_ntop(AF_INET, &laddr.sin_addr, cl->local_ip, sizeof(cl->local_ip));
        } else {
            ml_strlcpy(cl->local_ip, "0.0.0.0", sizeof(cl->local_ip));
        }

#ifdef _WIN32
        HANDLE h = CreateThread(NULL, 0, ml_client_thread, cl, 0, NULL);
        if (h) CloseHandle(h); else { ml_close(cs); free(cl); }
#else
        pthread_t th;
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        pthread_attr_setstacksize(&attr, 256 * 1024);
        if (pthread_create(&th, &attr, ml_client_thread, cl) != 0) { ml_close(cs); free(cl); }
        pthread_attr_destroy(&attr);
#endif
    }
    if (ls != ML_INVALID_SOCK) ml_close(ls);
    return 0;
}

/* ---------- STATS SAMPLER ---------- */
#ifdef _WIN32
static DWORD WINAPI ml_stats_thread(LPVOID unused) { (void)unused;
#else
static void *ml_stats_thread(void *unused) { (void)unused;
#endif
    int64_t prev_tx = 0, prev_rx = 0;
    uint64_t prev_t = ml_now_ms();
    while (!g_stop) {
        ml_sleep_ms(500);
        uint64_t now = ml_now_ms();
        double dt = (double)(now - prev_t) / 1000.0;
        if (dt < 0.1) continue;
        prev_t = now;

        int64_t tx = g_total_tx, rx = g_total_rx;
        ml_mutex_lock(&g_lock);
        g_total_tx_mbps = ((double)(tx - prev_tx) * 8.0) / (dt * 1e6);
        g_total_rx_mbps = ((double)(rx - prev_rx) * 8.0) / (dt * 1e6);
        prev_tx = tx; prev_rx = rx;
        for (int i = 0; i < g_nic_count; i++) {
            int64_t nt = g_nics[i].tx_bytes;
            int64_t nr = g_nics[i].rx_bytes;
            g_nics[i].tx_mbps = ((double)(nt - g_nics[i].prev_tx) * 8.0) / (dt * 1e6);
            g_nics[i].rx_mbps = ((double)(nr - g_nics[i].prev_rx) * 8.0) / (dt * 1e6);
            g_nics[i].prev_tx = nt;
            g_nics[i].prev_rx = nr;
        }
        ml_mutex_unlock(&g_lock);
    }
    return 0;
}

static void ml_bar(double mbps, double scale_max, char *out, int w) {
    double f = mbps / scale_max;
    if (f > 1.0) f = 1.0;
    if (f < 0.0) f = 0.0;
    int fill = (int)(f * w);
    for (int i = 0; i < w; i++) out[i] = i < fill ? '#' : '.';
    out[w] = '\0';
}

static void ml_run_tui(void) {
#ifdef _WIN32
    HANDLE hOut = GetStdHandle(STD_OUTPUT_HANDLE);
    DWORD mode = 0;
    if (GetConsoleMode(hOut, &mode)) SetConsoleMode(hOut, mode | 0x0004 /* ENABLE_VIRTUAL_TERMINAL_PROCESSING */);
#else
    struct termios orig_t, raw_t;
    int have_tty = isatty(STDIN_FILENO);
    if (have_tty) {
        tcgetattr(STDIN_FILENO, &orig_t);
        raw_t = orig_t;
        raw_t.c_lflag &= (tcflag_t)~(ICANON | ECHO);
        raw_t.c_cc[VMIN] = 0; raw_t.c_cc[VTIME] = 0;
        tcsetattr(STDIN_FILENO, TCSANOW, &raw_t);
    }
#endif

    while (!g_stop) {
        char txbar[29], rxbar[29];
        ml_mutex_lock(&g_lock);
        ml_bar(g_total_tx_mbps, 3000.0, txbar, 28);
        ml_bar(g_total_rx_mbps, 3000.0, rxbar, 28);

        printf("\033[2J\033[H");
        printf("\033[1;35m  MaterialHost v%s\033[0m  (Multi-NIC Speedtest Server · %s)\n", ML_VERSION, g_hostname);
        printf("  ==================================================================\n");
        printf("  Status : \033[1;32mLISTENING\033[0m   0.0.0.0:%d (TCP + UDP Discovery)   Streams: %d\n", g_port, g_active);
        printf("  ------------------------------------------------------------------\n");
        printf("  TOTAL TX (DL): [%s] \033[1;36m%7.1f Mbps\033[0m (%.2f Gbps)\n", txbar, g_total_tx_mbps, g_total_tx_mbps / 1000.0);
        printf("  TOTAL RX (UL): [%s] \033[1;33m%7.1f Mbps\033[0m (%.2f Gbps)\n", rxbar, g_total_rx_mbps, g_total_rx_mbps / 1000.0);
        printf("  ------------------------------------------------------------------\n");
        printf("  Adapters / Interfaces (%d):\n", g_nic_count);
        for (int i = 0; i < g_nic_count; i++) {
            printf("    %-15s  %-18.18s  TX %7.1f  RX %7.1f Mbps\n",
                   g_nics[i].ip, g_nics[i].name, g_nics[i].tx_mbps, g_nics[i].rx_mbps);
        }
        ml_mutex_unlock(&g_lock);
        printf("  ==================================================================\n");
        printf("  [r] Refresh NICs   [p] Change Port   [q] Quit\n");
        fflush(stdout);

        int ch = 0;
        for (int t = 0; t < 8 && !g_stop; t++) {
#ifdef _WIN32
            if (_kbhit()) { ch = _getch(); break; }
#else
            unsigned char b = 0;
            if (read(STDIN_FILENO, &b, 1) == 1) { ch = b; break; }
#endif
            ml_sleep_ms(60);
        }
        if (!ch) continue;
        ch = tolower(ch);
        if (ch == 'q') { g_stop = 1; break; }
        else if (ch == 'r') { ml_scan_nics(); }
        else if (ch == 'p') {
#ifndef _WIN32
            if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &orig_t);
#endif
            char buf[32];
            printf("\n  New port (1-65535): ");
            fflush(stdout);
            if (fgets(buf, sizeof(buf), stdin)) {
                int np = atoi(buf);
                if (np >= 1 && np <= 65535) { g_port = np; g_restart = 1; }
            }
#ifndef _WIN32
            if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &raw_t);
#endif
        }
    }

#ifndef _WIN32
    if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &orig_t);
#endif
}

static void on_sig(int sig) { (void)sig; g_stop = 1; }

int main(int argc, char **argv) {
#ifdef _WIN32
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) return 1;
#else
    signal(SIGPIPE, SIG_IGN);
#endif
    signal(SIGINT, on_sig);
    signal(SIGTERM, on_sig);

    for (int i = 1; i < argc; i++) {
        if ((strcmp(argv[i], "-p") == 0 || strcmp(argv[i], "--port") == 0) && i + 1 < argc) {
            int p = atoi(argv[++i]);
            if (p >= 1 && p <= 65535) g_port = p;
        } else if (strcmp(argv[i], "--no-tui") == 0 || strcmp(argv[i], "-q") == 0) {
            g_tui = 0;
        } else if (strcmp(argv[i], "-h") == 0 || strcmp(argv[i], "--help") == 0) {
            printf("MaterialHost v%s — Multi-NIC Speedtest Server\n"
                   "Usage: %s [-p port] [--no-tui]\n", ML_VERSION, argv[0]);
            return 0;
        }
    }

    ml_mutex_init(&g_lock);
    if (gethostname(g_hostname, sizeof(g_hostname) - 1) != 0) ml_strlcpy(g_hostname, "Host", sizeof(g_hostname));
    ml_init_rand();
    ml_scan_nics();

#ifdef _WIN32
    HANDLE hAcc = CreateThread(NULL, 0, ml_accept_thread, NULL, 0, NULL);
    HANDLE hUdp = CreateThread(NULL, 0, ml_udp_thread, NULL, 0, NULL);
    HANDLE hSt  = CreateThread(NULL, 0, ml_stats_thread, NULL, 0, NULL);
#else
    pthread_t hAcc, hUdp, hSt;
    pthread_create(&hAcc, NULL, ml_accept_thread, NULL);
    pthread_create(&hUdp, NULL, ml_udp_thread, NULL);
    pthread_create(&hSt,  NULL, ml_stats_thread, NULL);
#endif

    ml_sleep_ms(120);
    if (g_tui) {
        ml_run_tui();
    } else {
        printf("MaterialHost v%s listening on 0.0.0.0:%d (TCP + UDP discovery)\n", ML_VERSION, g_port);
        for (int i = 0; i < g_nic_count; i++) printf("  NIC: %s (%s)\n", g_nics[i].ip, g_nics[i].name);
        fflush(stdout);
        while (!g_stop) ml_sleep_ms(200);
    }

    g_stop = 1;
#ifdef _WIN32
    if (hAcc) { WaitForSingleObject(hAcc, 1000); CloseHandle(hAcc); }
    if (hUdp) { WaitForSingleObject(hUdp, 1000); CloseHandle(hUdp); }
    if (hSt)  { WaitForSingleObject(hSt,  1000); CloseHandle(hSt);  }
    WSACleanup();
#else
    pthread_join(hAcc, NULL);
    pthread_join(hUdp, NULL);
    pthread_join(hSt,  NULL);
#endif
    free(g_rand_buf);
    return 0;
}
