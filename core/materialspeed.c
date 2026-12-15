/* ==========================================================================
 * MaterialSpeed — Ultra-Compact Pure-C Speedtest Server Core (POSIX + Win32)
 * Targets: OpenWrt (ARM64/MIPS/ARM/x86_64), Linux (CLI/TUI/systemd), Windows
 * Zero external dependencies. Embedded Material 3 Expressive Web UI.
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
  #include <windows.h>
  #include <conio.h>
  typedef SOCKET ms_sock_t;
  #define MS_INVALID_SOCK INVALID_SOCKET
  #define ms_close_sock(s) closesocket(s)
  #define ms_sleep_ms(ms) Sleep(ms)
  typedef CRITICAL_SECTION ms_mutex_t;
  #define ms_mutex_init(m) InitializeCriticalSection(m)
  #define ms_mutex_lock(m) EnterCriticalSection(m)
  #define ms_mutex_unlock(m) LeaveCriticalSection(m)
#else
  #include <arpa/inet.h>
  #include <fcntl.h>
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
  typedef int ms_sock_t;
  #define MS_INVALID_SOCK (-1)
  #define ms_close_sock(s) close(s)
  #define ms_sleep_ms(ms) usleep((useconds_t)(ms) * 1000)
  typedef pthread_mutex_t ms_mutex_t;
  #define ms_mutex_init(m) pthread_mutex_init((m), NULL)
  #define ms_mutex_lock(m) pthread_mutex_lock(m)
  #define ms_mutex_unlock(m) pthread_mutex_unlock(m)
#endif

#include "web_assets.h"

#define MS_VERSION          "1.0"
#ifdef MS_PLATFORM_OPENWRT
  #define MS_RAND_BUF_SIZE  (1024 * 1024)       /* 1 MB router-friendly buffer */
  #define MS_IO_CHUNK       (128 * 1024)
  #define MS_SOCK_BUF       (512 * 1024)
#else
  #define MS_RAND_BUF_SIZE  (4 * 1024 * 1024)   /* 4 MB high-throughput buffer */
  #define MS_IO_CHUNK       (512 * 1024)
  #define MS_SOCK_BUF       (2 * 1024 * 1024)
#endif
#define MS_STATS_FLUSH      (4 * 1024 * 1024)
#define MS_MAX_DL_BYTES     (1024LL * 1024 * 1024)
#define MS_MAX_RESULTS      30

#ifndef MS_PLATFORM_NAME
  #ifdef MS_PLATFORM_OPENWRT
    #define MS_PLATFORM_NAME "OpenWrt"
  #elif defined(_WIN32)
    #define MS_PLATFORM_NAME "Windows"
  #elif defined(__ANDROID__)
    #define MS_PLATFORM_NAME "Android"
  #else
    #define MS_PLATFORM_NAME "Linux"
  #endif
#endif

typedef struct {
    char bind_ip[64];
    int  port;
    char palette[24];
    char title[64];
    char badge[96];
    char default_unit[16];
    char platform[32];
    char hostname[64];
    int  streams;
    int  duration;
    int  dl_chunk_mb;
    char config_path[256];
    int  tui_mode;
    int  quiet;
} ms_config_t;

typedef struct {
    char   time_str[16];
    char   client_ip[64];
    double dl_mbps;
    double ul_mbps;
    double ping_ms;
    double jitter_ms;
} ms_result_t;

typedef struct {
    ms_sock_t sock;
    char      remote_ip[64];
} ms_client_arg_t;

static ms_config_t g_cfg;
static ms_mutex_t  g_lock;
static uint8_t    *g_rand_buf = NULL;
static volatile int g_stop = 0;
static volatile int g_reload_cfg = 0;
static volatile int g_restart_listener = 0;
static ms_sock_t   g_listen_sock = MS_INVALID_SOCK;

/* Telemetry counters (protected by g_lock or atomic builtins) */
static volatile int64_t g_total_tx = 0;
static volatile int64_t g_total_rx = 0;
static volatile int     g_active_conns = 0;
static double           g_tx_mbps = 0.0;
static double           g_rx_mbps = 0.0;

static ms_result_t g_results[MS_MAX_RESULTS];
static int         g_result_count = 0;

/* ---------- TIME & ATOMICS ---------- */
static uint64_t ms_now_ms(void) {
#ifdef _WIN32
    return (uint64_t)GetTickCount64();
#else
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000ULL + (uint64_t)(ts.tv_nsec / 1000000ULL);
#endif
}

static void ms_add_tx(int64_t n) {
#ifdef _WIN32
    InterlockedAdd64(&g_total_tx, n);
#else
    __sync_fetch_and_add(&g_total_tx, n);
#endif
}

static void ms_add_rx(int64_t n) {
#ifdef _WIN32
    InterlockedAdd64(&g_total_rx, n);
#else
    __sync_fetch_and_add(&g_total_rx, n);
#endif
}

static int ms_inc_conns(void) {
#ifdef _WIN32
    return (int)InterlockedIncrement((volatile LONG *)&g_active_conns);
#else
    return __sync_add_and_fetch(&g_active_conns, 1);
#endif
}

static int ms_dec_conns(void) {
#ifdef _WIN32
    return (int)InterlockedDecrement((volatile LONG *)&g_active_conns);
#else
    return __sync_sub_and_fetch(&g_active_conns, 1);
#endif
}

/* ---------- HELPERS ---------- */
static void ms_strlcpy(char *dst, const char *src, size_t sz) {
    if (!sz) return;
    if (!src) { dst[0] = '\0'; return; }
    size_t len = strlen(src);
    if (len >= sz) len = sz - 1;
    memcpy(dst, src, len);
    dst[len] = '\0';
}

static void ms_json_escape(const char *src, char *dst, size_t dst_sz) {
    size_t j = 0;
    for (size_t i = 0; src && src[i] && j + 2 < dst_sz; i++) {
        unsigned char c = (unsigned char)src[i];
        if (c == '"' || c == '\\') {
            dst[j++] = '\\';
            dst[j++] = (char)c;
        } else if (c >= 0x20) {
            dst[j++] = (char)c;
        }
    }
    dst[j] = '\0';
}

static int ms_strncasecmp(const char *a, const char *b, size_t n) {
    for (size_t i = 0; i < n; i++) {
        int ca = tolower((unsigned char)a[i]);
        int cb = tolower((unsigned char)b[i]);
        if (ca != cb || ca == 0) return ca - cb;
    }
    return 0;
}

static void ms_init_rand_buffer(void) {
    g_rand_buf = (uint8_t *)malloc(MS_RAND_BUF_SIZE);
    if (!g_rand_buf) { fprintf(stderr, "OOM allocating random buffer\n"); exit(1); }
    uint64_t x = 0x9E3779B97F4A7C15ULL ^ (uint64_t)time(NULL);
    for (size_t i = 0; i < MS_RAND_BUF_SIZE; i += 8) {
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        uint64_t v = x * 0x2545F4914F6CDD1DULL;
        memcpy(g_rand_buf + i, &v, 8);
    }
}

static void ms_trim(char *s) {
    char *p = s;
    while (*p && isspace((unsigned char)*p)) p++;
    if (p != s) memmove(s, p, strlen(p) + 1);
    size_t len = strlen(s);
    while (len > 0 && isspace((unsigned char)s[len - 1])) s[--len] = '\0';
}

static void ms_load_config_file(const char *path) {
    if (!path || !path[0]) return;
    FILE *f = fopen(path, "r");
    if (!f) return;
    char line[512];
    ms_mutex_lock(&g_lock);
    while (fgets(line, sizeof(line), f)) {
        ms_trim(line);
        if (!line[0] || line[0] == '#' || line[0] == ';') continue;
        char *eq = strchr(line, '=');
        if (!eq) continue;
        *eq = '\0';
        char *k = line;
        char *v = eq + 1;
        ms_trim(k);
        ms_trim(v);
        if (strcmp(k, "bind") == 0 && v[0]) ms_strlcpy(g_cfg.bind_ip, v, sizeof(g_cfg.bind_ip));
        else if (strcmp(k, "port") == 0) { int p = atoi(v); if (p >= 1 && p <= 65535) g_cfg.port = p; }
        else if (strcmp(k, "palette") == 0 && v[0]) ms_strlcpy(g_cfg.palette, v, sizeof(g_cfg.palette));
        else if (strcmp(k, "title") == 0 && v[0]) ms_strlcpy(g_cfg.title, v, sizeof(g_cfg.title));
        else if (strcmp(k, "badge") == 0) ms_strlcpy(g_cfg.badge, v, sizeof(g_cfg.badge));
        else if (strcmp(k, "unit") == 0 && (strcmp(v, "mbps") == 0 || strcmp(v, "mbs") == 0))
            ms_strlcpy(g_cfg.default_unit, v, sizeof(g_cfg.default_unit));
        else if (strcmp(k, "platform") == 0 && v[0]) ms_strlcpy(g_cfg.platform, v, sizeof(g_cfg.platform));
        else if (strcmp(k, "streams") == 0) { int n = atoi(v); if (n >= 1 && n <= 32) g_cfg.streams = n; }
        else if (strcmp(k, "duration") == 0) { int n = atoi(v); if (n >= 2 && n <= 60) g_cfg.duration = n; }
        else if (strcmp(k, "chunk") == 0) { int n = atoi(v); if (n >= 4 && n <= 128) g_cfg.dl_chunk_mb = n; }
    }
    ms_mutex_unlock(&g_lock);
    fclose(f);
}

/* ---------- SOCKET I/O ---------- */
static int ms_send_all(ms_sock_t sock, const void *buf, size_t len) {
    const uint8_t *p = (const uint8_t *)buf;
    size_t rem = len;
    while (rem > 0) {
#ifdef _WIN32
        int n = send(sock, (const char *)p, (int)(rem > 1048576 ? 1048576 : rem), 0);
#else
        ssize_t n = send(sock, p, rem, MSG_NOSIGNAL);
#endif
        if (n <= 0) return -1;
        p += n;
        rem -= (size_t)n;
    }
    return 0;
}

static int ms_send_simple(ms_sock_t sock, int code, const char *reason,
                          const char *ctype, const void *body, size_t body_len, int keep_alive) {
    char hdr[512];
    int hlen = snprintf(hdr, sizeof(hdr),
        "HTTP/1.1 %d %s\r\n"
        "Content-Type: %s\r\n"
        "Content-Length: %llu\r\n"
        "Cache-Control: no-store\r\n"
        "Access-Control-Allow-Origin: *\r\n"
        "Connection: %s\r\n\r\n",
        code, reason, ctype, (unsigned long long)body_len,
        keep_alive ? "keep-alive" : "close");
    if (ms_send_all(sock, hdr, (size_t)hlen) < 0) return -1;
    if (body_len > 0 && ms_send_all(sock, body, body_len) < 0) return -1;
    return 0;
}

static int64_t ms_parse_query_i64(const char *q, const char *key, int64_t defv) {
    if (!q || !q[0]) return defv;
    size_t klen = strlen(key);
    const char *p = q;
    while (*p) {
        if (ms_strncasecmp(p, key, klen) == 0 && p[klen] == '=') {
            return strtoll(p + klen + 1, NULL, 10);
        }
        const char *amp = strchr(p, '&');
        if (!amp) break;
        p = amp + 1;
    }
    return defv;
}

static double ms_parse_form_double(const char *form, const char *key) {
    if (!form || !form[0]) return 0.0;
    size_t klen = strlen(key);
    const char *p = form;
    while (*p) {
        if (ms_strncasecmp(p, key, klen) == 0 && p[klen] == '=') {
            return strtod(p + klen + 1, NULL);
        }
        const char *amp = strchr(p, '&');
        if (!amp) break;
        p = amp + 1;
    }
    return 0.0;
}

static int ms_find_header_end(const uint8_t *buf, int off, int len) {
    int end = off + len - 3;
    for (int i = off; i < end; i++) {
        if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n')
            return i;
    }
    return -1;
}

static int ms_read_byte_buf(ms_sock_t sock, uint8_t *hbuf, int hcap, int *off, int *len) {
    if (*len > 0) {
        int b = hbuf[(*off)++];
        (*len)--;
        return b;
    }
    int n = (int)recv(sock, (char *)hbuf, hcap, 0);
    if (n <= 0) return -1;
    *off = 1;
    *len = n - 1;
    return hbuf[0];
}

static int64_t ms_drain_chunked(ms_sock_t sock, uint8_t *hbuf, int hcap, int *off, int *len, uint8_t *dbuf) {
    int64_t total = 0;
    while (!g_stop) {
        char szline[32];
        int pos = 0, prev = -1;
        while (1) {
            int b = ms_read_byte_buf(sock, hbuf, hcap, off, len);
            if (b < 0) return total;
            if (prev == '\r' && b == '\n') break;
            if (b != '\r' && pos < (int)sizeof(szline) - 1) szline[pos++] = (char)b;
            prev = b;
        }
        szline[pos] = '\0';
        char *semi = strchr(szline, ';');
        if (semi) *semi = '\0';
        long chunk_sz = strtol(szline, NULL, 16);
        if (chunk_sz <= 0) {
            ms_read_byte_buf(sock, hbuf, hcap, off, len);
            ms_read_byte_buf(sock, hbuf, hcap, off, len);
            return total;
        }
        long rem = chunk_sz;
        if (*len > 0) {
            long take = (*len < rem) ? *len : rem;
            *off += (int)take;
            *len -= (int)take;
            rem -= take;
            total += take;
            ms_add_rx(take);
        }
        while (rem > 0 && !g_stop) {
            int want = (rem > MS_IO_CHUNK) ? MS_IO_CHUNK : (int)rem;
            int n = (int)recv(sock, (char *)dbuf, want, 0);
            if (n <= 0) return total;
            rem -= n;
            total += n;
            ms_add_rx(n);
        }
        ms_read_byte_buf(sock, hbuf, hcap, off, len);
        ms_read_byte_buf(sock, hbuf, hcap, off, len);
    }
    return total;
}

static void ms_enable_fast_loopback(ms_sock_t s) {
#ifdef _WIN32
    int on = 1;
    DWORD out = 0;
    WSAIoctl(s, 0x98000010UL /* SIO_LOOPBACK_FAST_PATH */, &on, sizeof(on), NULL, 0, &out, NULL, NULL);
#else
    (void)s;
#endif
}

/* ---------- CLIENT HANDLER ---------- */
static void ms_handle_client_impl(ms_sock_t sock, const char *remote_ip) {
    ms_inc_conns();

    int one = 1;
    int buf_sz = MS_SOCK_BUF;
    setsockopt(sock, IPPROTO_TCP, TCP_NODELAY, (const char *)&one, sizeof(one));
    setsockopt(sock, SOL_SOCKET, SO_SNDBUF, (const char *)&buf_sz, sizeof(buf_sz));
    setsockopt(sock, SOL_SOCKET, SO_RCVBUF, (const char *)&buf_sz, sizeof(buf_sz));
    ms_enable_fast_loopback(sock);
#ifdef _WIN32
    DWORD tv = 15000;
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, (const char *)&tv, sizeof(tv));
    setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, (const char *)&tv, sizeof(tv));
#else
    struct timeval tv;
    tv.tv_sec = 15;
    tv.tv_usec = 0;
    setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(sock, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
#endif

    uint8_t hbuf[8192];
    uint8_t *dbuf = NULL;
    int hoff = 0, hlen = 0;

    while (!g_stop) {
        int hend = -1;
        while (hend < 0) {
            hend = ms_find_header_end(hbuf, hoff, hlen);
            if (hend >= 0) break;
            if (hoff > 0) {
                memmove(hbuf, hbuf + hoff, (size_t)hlen);
                hoff = 0;
            }
            if (hlen >= (int)sizeof(hbuf) - 1) goto done;
            int n = (int)recv(sock, (char *)hbuf + hlen, (int)sizeof(hbuf) - 1 - hlen, 0);
            if (n <= 0) goto done;
            hlen += n;
        }

        int req_hdr_bytes = (hend - hoff) + 4;
        hbuf[hend] = '\0';
        char *hdr_str = (char *)(hbuf + hoff);
        hoff += req_hdr_bytes;
        hlen -= req_hdr_bytes;

        /* Parse request line */
        char method[16] = {0}, raw_url[512] = {0};
        if (sscanf(hdr_str, "%15s %511s", method, raw_url) < 2) goto done;

        char path[256] = {0}, query[256] = {0};
        char *qmark = strchr(raw_url, '?');
        if (qmark) {
            *qmark = '\0';
            ms_strlcpy(path, raw_url, sizeof(path));
            ms_strlcpy(query, qmark + 1, sizeof(query));
        } else {
            ms_strlcpy(path, raw_url, sizeof(path));
        }

        /* Parse headers */
        int64_t content_len = 0;
        int is_chunked = 0, expect_100 = 0, keep_alive = 1;
        char *line = strstr(hdr_str, "\r\n");
        while (line) {
            line += 2;
            char *next = strstr(line, "\r\n");
            if (ms_strncasecmp(line, "content-length:", 15) == 0) {
                content_len = strtoll(line + 15, NULL, 10);
            } else if (ms_strncasecmp(line, "transfer-encoding:", 18) == 0) {
                if (strstr(line + 18, "chunked")) is_chunked = 1;
            } else if (ms_strncasecmp(line, "expect:", 7) == 0) {
                if (strstr(line + 7, "100-continue")) expect_100 = 1;
            } else if (ms_strncasecmp(line, "connection:", 11) == 0) {
                const char *v = line + 11;
                while (*v == ' ') v++;
                if (ms_strncasecmp(v, "close", 5) == 0) keep_alive = 0;
            }
            line = next;
        }

        if (strcmp(method, "OPTIONS") == 0) {
            const char *opt =
                "HTTP/1.1 204 No Content\r\n"
                "Access-Control-Allow-Origin: *\r\n"
                "Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n"
                "Access-Control-Allow-Headers: *\r\n"
                "Content-Length: 0\r\n"
                "Connection: keep-alive\r\n\r\n";
            if (ms_send_all(sock, opt, strlen(opt)) < 0) goto done;
            continue;
        }

        if (strcmp(path, "/api/ping") == 0) {
            if (strcmp(method, "HEAD") == 0) {
                const char *r =
                    "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                    "Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\n"
                    "Content-Length: 0\r\nConnection: keep-alive\r\n\r\n";
                if (ms_send_all(sock, r, strlen(r)) < 0) goto done;
            } else {
                const char *r =
                    "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"
                    "Cache-Control: no-store\r\nAccess-Control-Allow-Origin: *\r\n"
                    "Content-Length: 2\r\nConnection: keep-alive\r\n\r\nok";
                if (ms_send_all(sock, r, strlen(r)) < 0) goto done;
            }
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/config") == 0 || strcmp(path, "/api/info") == 0) {
            char eh[128], eb[128], ep[64], et[128], ebadge[200], eplat[64], eunit[32];
            char auto_badge[128];
            int port, streams, duration, chunk;

            ms_mutex_lock(&g_lock);
            ms_json_escape(g_cfg.hostname, eh, sizeof(eh));
            ms_json_escape(g_cfg.bind_ip, eb, sizeof(eb));
            ms_json_escape(g_cfg.palette, ep, sizeof(ep));
            ms_json_escape(g_cfg.title[0] ? g_cfg.title : "MaterialSpeed", et, sizeof(et));
            ms_json_escape(g_cfg.platform, eplat, sizeof(eplat));
            ms_json_escape(g_cfg.default_unit, eunit, sizeof(eunit));
            if (g_cfg.badge[0]) {
                ms_json_escape(g_cfg.badge, ebadge, sizeof(ebadge));
            } else if (strcmp(g_cfg.platform, g_cfg.hostname) == 0) {
                ms_json_escape(g_cfg.platform, ebadge, sizeof(ebadge));
            } else {
                snprintf(auto_badge, sizeof(auto_badge), "%s \xC2\xB7 %s", g_cfg.platform, g_cfg.hostname);
                ms_json_escape(auto_badge, ebadge, sizeof(ebadge));
            }
            port = g_cfg.port;
            streams = g_cfg.streams;
            duration = g_cfg.duration;
            chunk = g_cfg.dl_chunk_mb;
            ms_mutex_unlock(&g_lock);

            char json[1024];
            int jlen = snprintf(json, sizeof(json),
                "{\"name\":\"MaterialSpeed\",\"version\":\"%s\",\"platform\":\"%s\","
                "\"hostname\":\"%s\",\"bind\":\"%s\",\"port\":%d,\"palette\":\"%s\","
                "\"title\":\"%s\",\"badge\":\"%s\",\"defaultUnit\":\"%s\","
                "\"streams\":%d,\"duration\":%d,\"dlChunkMb\":%d}",
                MS_VERSION, eplat, eh, eb, port, ep, et, ebadge, eunit,
                streams, duration, chunk);
            if (ms_send_simple(sock, 200, "OK", "application/json; charset=utf-8", json, (size_t)jlen, keep_alive) < 0)
                goto done;
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/stats") == 0) {
            char *jbuf = (char *)malloc(8192);
            if (!jbuf) goto done;
            int pos = 0;
            ms_mutex_lock(&g_lock);
            pos += snprintf(jbuf + pos, 8192 - (size_t)pos,
                "{\"running\":true,\"bind\":\"%s\",\"port\":%d,\"activeConnections\":%d,"
                "\"totalTxBytes\":%lld,\"totalRxBytes\":%lld,\"txMbps\":%.2f,\"rxMbps\":%.2f,\"recentTests\":[",
                g_cfg.bind_ip, g_cfg.port, g_active_conns,
                (long long)g_total_tx, (long long)g_total_rx, g_tx_mbps, g_rx_mbps);
            for (int i = 0; i < g_result_count && pos < 7900; i++) {
                char eip[128];
                ms_json_escape(g_results[i].client_ip, eip, sizeof(eip));
                pos += snprintf(jbuf + pos, 8192 - (size_t)pos,
                    "%s{\"time\":\"%s\",\"ip\":\"%s\",\"dl\":%.2f,\"ul\":%.2f,\"ping\":%.2f,\"jitter\":%.2f}",
                    i > 0 ? "," : "", g_results[i].time_str, eip,
                    g_results[i].dl_mbps, g_results[i].ul_mbps,
                    g_results[i].ping_ms, g_results[i].jitter_ms);
            }
            pos += snprintf(jbuf + pos, 8192 - (size_t)pos, "]}");
            ms_mutex_unlock(&g_lock);
            int rc = ms_send_simple(sock, 200, "OK", "application/json; charset=utf-8", jbuf, (size_t)pos, keep_alive);
            free(jbuf);
            if (rc < 0 || !keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/results/clear") == 0 && strcmp(method, "POST") == 0) {
            ms_mutex_lock(&g_lock);
            g_result_count = 0;
            ms_mutex_unlock(&g_lock);
            if (ms_send_simple(sock, 200, "OK", "application/json", "{\"ok\":true}", 11, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/result") == 0 && strcmp(method, "POST") == 0) {
            int want = (int)(content_len > 2048 ? 2048 : (content_len < 0 ? 0 : content_len));
            char body[2050];
            int got = 0;
            if (hlen > 0 && want > 0) {
                int take = (hlen < want) ? hlen : want;
                memcpy(body, hbuf + hoff, (size_t)take);
                hoff += take;
                hlen -= take;
                got += take;
            }
            while (got < want) {
                int n = (int)recv(sock, body + got, want - got, 0);
                if (n <= 0) break;
                got += n;
            }
            body[got] = '\0';

            ms_result_t rec;
            memset(&rec, 0, sizeof(rec));
            time_t now = time(NULL);
            struct tm *lt = localtime(&now);
            if (lt) snprintf(rec.time_str, sizeof(rec.time_str), "%02d:%02d:%02d", lt->tm_hour, lt->tm_min, lt->tm_sec);
            ms_strlcpy(rec.client_ip, remote_ip, sizeof(rec.client_ip));
            rec.dl_mbps = ms_parse_form_double(body, "dl");
            rec.ul_mbps = ms_parse_form_double(body, "ul");
            rec.ping_ms = ms_parse_form_double(body, "ping");
            rec.jitter_ms = ms_parse_form_double(body, "jitter");

            ms_mutex_lock(&g_lock);
            if (g_result_count < MS_MAX_RESULTS) g_result_count++;
            for (int i = g_result_count - 1; i > 0; i--) g_results[i] = g_results[i - 1];
            g_results[0] = rec;
            ms_mutex_unlock(&g_lock);

            if (ms_send_simple(sock, 200, "OK", "application/json", "{\"ok\":true}", 11, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/download") == 0) {
            int64_t sz = ms_parse_query_i64(query, "size", 32LL * 1024 * 1024);
            if (sz < 1024) sz = 1024;
            if (sz > MS_MAX_DL_BYTES) sz = MS_MAX_DL_BYTES;

            char hdr[384];
            int hsz = snprintf(hdr, sizeof(hdr),
                "HTTP/1.1 200 OK\r\n"
                "Content-Type: application/octet-stream\r\n"
                "Content-Length: %lld\r\n"
                "Cache-Control: no-store\r\n"
                "Content-Encoding: identity\r\n"
                "Access-Control-Allow-Origin: *\r\n"
                "Connection: %s\r\n\r\n",
                (long long)sz, keep_alive ? "keep-alive" : "close");
            if (ms_send_all(sock, hdr, (size_t)hsz) < 0) goto done;

            int64_t rem = sz;
            size_t off = 0;
            int64_t pending_tx = 0;
            while (rem > 0 && !g_stop) {
                size_t chunk = (rem > MS_IO_CHUNK) ? MS_IO_CHUNK : (size_t)rem;
                if (off + chunk > MS_RAND_BUF_SIZE) off = 0;
                if (ms_send_all(sock, g_rand_buf + off, chunk) < 0) {
                    if (pending_tx > 0) ms_add_tx(pending_tx);
                    goto done;
                }
                pending_tx += (int64_t)chunk;
                if (pending_tx >= MS_STATS_FLUSH) {
                    ms_add_tx(pending_tx);
                    pending_tx = 0;
                }
                rem -= (int64_t)chunk;
                off += chunk;
            }
            if (pending_tx > 0) ms_add_tx(pending_tx);
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/api/upload") == 0 && strcmp(method, "POST") == 0) {
            if (expect_100) {
                const char *c100 = "HTTP/1.1 100 Continue\r\n\r\n";
                if (ms_send_all(sock, c100, strlen(c100)) < 0) goto done;
            }
            if (!dbuf) {
                dbuf = (uint8_t *)malloc(MS_IO_CHUNK);
                if (!dbuf) goto done;
            }
            uint64_t t0 = ms_now_ms();
            int64_t received = 0;
            if (is_chunked) {
                received = ms_drain_chunked(sock, hbuf, (int)sizeof(hbuf) - 1, &hoff, &hlen, dbuf);
            } else {
                if (hlen > 0 && content_len > 0) {
                    int64_t take = (hlen < content_len) ? hlen : content_len;
                    hoff += (int)take;
                    hlen -= (int)take;
                    received += take;
                    ms_add_rx(take);
                }
                int64_t rem = content_len - received;
                int64_t pending_rx = 0;
                while (rem > 0 && !g_stop) {
                    int want = (rem > MS_IO_CHUNK) ? MS_IO_CHUNK : (int)rem;
                    int n = (int)recv(sock, (char *)dbuf, want, 0);
                    if (n <= 0) {
                        if (pending_rx > 0) ms_add_rx(pending_rx);
                        goto done;
                    }
                    received += n;
                    rem -= n;
                    pending_rx += n;
                    if (pending_rx >= MS_STATS_FLUSH) {
                        ms_add_rx(pending_rx);
                        pending_rx = 0;
                    }
                }
                if (pending_rx > 0) ms_add_rx(pending_rx);
            }
            uint64_t dt = ms_now_ms() - t0;
            char resp[128];
            int rlen = snprintf(resp, sizeof(resp), "{\"received\":%lld,\"elapsedMs\":%llu}",
                                (long long)received, (unsigned long long)dt);
            if (ms_send_simple(sock, 200, "OK", "application/json", resp, (size_t)rlen, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }

        if (strcmp(path, "/") == 0 || strcmp(path, "/index.html") == 0) {
            if (ms_send_simple(sock, 200, "OK", "text/html; charset=utf-8", ms_asset_index_html, ms_asset_index_html_len, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }
        if (strcmp(path, "/styles.css") == 0) {
            if (ms_send_simple(sock, 200, "OK", "text/css; charset=utf-8", ms_asset_styles_css, ms_asset_styles_css_len, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }
        if (strcmp(path, "/app.js") == 0) {
            if (ms_send_simple(sock, 200, "OK", "application/javascript; charset=utf-8", ms_asset_app_js, ms_asset_app_js_len, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }
        if (strcmp(path, "/favicon.svg") == 0) {
            if (ms_send_simple(sock, 200, "OK", "image/svg+xml", ms_asset_favicon_svg, ms_asset_favicon_svg_len, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }
        if (strcmp(path, "/favicon.ico") == 0) {
            if (ms_send_simple(sock, 204, "No Content", "image/x-icon", "", 0, keep_alive) < 0) goto done;
            if (!keep_alive) goto done;
            continue;
        }

        if (ms_send_simple(sock, 404, "Not Found", "text/plain", "Not Found", 9, keep_alive) < 0) goto done;
        if (!keep_alive) goto done;
    }

done:
    if (dbuf) free(dbuf);
    ms_close_sock(sock);
    ms_dec_conns();
}

#ifdef _WIN32
static DWORD WINAPI ms_client_thread(LPVOID arg) {
    ms_client_arg_t *ca = (ms_client_arg_t *)arg;
    ms_handle_client_impl(ca->sock, ca->remote_ip);
    free(ca);
    return 0;
}
#else
static void *ms_client_thread(void *arg) {
    ms_client_arg_t *ca = (ms_client_arg_t *)arg;
    ms_handle_client_impl(ca->sock, ca->remote_ip);
    free(ca);
    return NULL;
}
#endif

/* ---------- TELEMETRY SAMPLER THREAD ---------- */
#ifdef _WIN32
static DWORD WINAPI ms_stats_thread(LPVOID unused) {
    (void)unused;
#else
static void *ms_stats_thread(void *unused) {
    (void)unused;
#endif
    int64_t prev_tx = 0, prev_rx = 0;
    uint64_t prev_t = ms_now_ms();
    while (!g_stop) {
        ms_sleep_ms(500);
        uint64_t now = ms_now_ms();
        double dt = (double)(now - prev_t) / 1000.0;
        if (dt < 0.1) continue;
        prev_t = now;
        int64_t tx = g_total_tx;
        int64_t rx = g_total_rx;
        double tx_m = ((double)(tx - prev_tx) * 8.0) / (dt * 1e6);
        double rx_m = ((double)(rx - prev_rx) * 8.0) / (dt * 1e6);
        prev_tx = tx;
        prev_rx = rx;
        ms_mutex_lock(&g_lock);
        g_tx_mbps = tx_m > 0 ? tx_m : 0.0;
        g_rx_mbps = rx_m > 0 ? rx_m : 0.0;
        ms_mutex_unlock(&g_lock);
    }
    return 0;
}

/* ---------- LISTENER ---------- */
static ms_sock_t ms_open_listener(const char *bind_ip, int port) {
    ms_sock_t s = socket(AF_INET, SOCK_STREAM, 0);
    if (s == MS_INVALID_SOCK) return MS_INVALID_SOCK;
    int one = 1;
    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, (const char *)&one, sizeof(one));
    ms_enable_fast_loopback(s);

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons((uint16_t)port);
    if (!bind_ip || !bind_ip[0] || strcmp(bind_ip, "0.0.0.0") == 0) {
        addr.sin_addr.s_addr = htonl(INADDR_ANY);
    } else if (inet_pton(AF_INET, bind_ip, &addr.sin_addr) != 1) {
        ms_close_sock(s);
        return MS_INVALID_SOCK;
    }

    if (bind(s, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        ms_close_sock(s);
        return MS_INVALID_SOCK;
    }
    if (listen(s, 128) != 0) {
        ms_close_sock(s);
        return MS_INVALID_SOCK;
    }
    return s;
}

#ifdef _WIN32
static DWORD WINAPI ms_accept_thread(LPVOID unused) {
    (void)unused;
#else
static void *ms_accept_thread(void *unused) {
    (void)unused;
#endif
    while (!g_stop) {
        if (g_reload_cfg) {
            g_reload_cfg = 0;
            char old_bind[64];
            int old_port;
            ms_mutex_lock(&g_lock);
            ms_strlcpy(old_bind, g_cfg.bind_ip, sizeof(old_bind));
            old_port = g_cfg.port;
            ms_mutex_unlock(&g_lock);
            ms_load_config_file(g_cfg.config_path);
            if (strcmp(old_bind, g_cfg.bind_ip) != 0 || old_port != g_cfg.port)
                g_restart_listener = 1;
        }
        if (g_restart_listener || g_listen_sock == MS_INVALID_SOCK) {
            g_restart_listener = 0;
            if (g_listen_sock != MS_INVALID_SOCK) {
                ms_close_sock(g_listen_sock);
                g_listen_sock = MS_INVALID_SOCK;
            }
            char bip[64];
            int port;
            ms_mutex_lock(&g_lock);
            ms_strlcpy(bip, g_cfg.bind_ip, sizeof(bip));
            port = g_cfg.port;
            ms_mutex_unlock(&g_lock);

            g_listen_sock = ms_open_listener(bip, port);
            if (g_listen_sock == MS_INVALID_SOCK) {
                if (!g_cfg.tui_mode) fprintf(stderr, "Failed to bind %s:%d\n", bip, port);
                ms_sleep_ms(1000);
                continue;
            }
        }

        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(g_listen_sock, &rfds);
        struct timeval tv;
        tv.tv_sec = 0;
        tv.tv_usec = 250000;
        int ready = select((int)g_listen_sock + 1, &rfds, NULL, NULL, &tv);
        if (ready <= 0) continue;

        struct sockaddr_in caddr;
        socklen_t clen = sizeof(caddr);
        ms_sock_t cs = accept(g_listen_sock, (struct sockaddr *)&caddr, &clen);
        if (cs == MS_INVALID_SOCK) continue;

        ms_client_arg_t *ca = (ms_client_arg_t *)malloc(sizeof(ms_client_arg_t));
        if (!ca) { ms_close_sock(cs); continue; }
        ca->sock = cs;
        if (!inet_ntop(AF_INET, &caddr.sin_addr, ca->remote_ip, sizeof(ca->remote_ip)))
            ms_strlcpy(ca->remote_ip, "unknown", sizeof(ca->remote_ip));

#ifdef _WIN32
        HANDLE th = CreateThread(NULL, 0, ms_client_thread, ca, 0, NULL);
        if (th) CloseHandle(th);
        else { ms_close_sock(cs); free(ca); }
#else
        pthread_t th;
        pthread_attr_t attr;
        pthread_attr_init(&attr);
        pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        pthread_attr_setstacksize(&attr, 256 * 1024);
        if (pthread_create(&th, &attr, ms_client_thread, ca) != 0) {
            ms_close_sock(cs);
            free(ca);
        }
        pthread_attr_destroy(&attr);
#endif
    }
    if (g_listen_sock != MS_INVALID_SOCK) {
        ms_close_sock(g_listen_sock);
        g_listen_sock = MS_INVALID_SOCK;
    }
    return 0;
}

/* ---------- INTERACTIVE ANSI TUI ---------- */
static void ms_print_urls(void) {
#ifndef _WIN32
    if (strcmp(g_cfg.bind_ip, "0.0.0.0") == 0) {
        struct ifaddrs *ifaddr = NULL;
        if (getifaddrs(&ifaddr) == 0) {
            for (struct ifaddrs *ifa = ifaddr; ifa; ifa = ifa->ifa_next) {
                if (!ifa->ifa_addr || ifa->ifa_addr->sa_family != AF_INET) continue;
                if (!(ifa->ifa_flags & IFF_UP)) continue;
                char ip[64];
                struct sockaddr_in *sin = (struct sockaddr_in *)ifa->ifa_addr;
                if (inet_ntop(AF_INET, &sin->sin_addr, ip, sizeof(ip))) {
                    if (strncmp(ip, "169.254.", 8) == 0) continue;
                    printf("    http://%s:%d  (%s)\n", ip, g_cfg.port, ifa->ifa_name);
                }
            }
            freeifaddrs(ifaddr);
            return;
        }
    }
#endif
    printf("    http://%s:%d\n",
           strcmp(g_cfg.bind_ip, "0.0.0.0") == 0 ? "127.0.0.1" : g_cfg.bind_ip,
           g_cfg.port);
}

static void ms_tui_bar(double mbps, char *out, int width) {
    double frac = mbps / 1000.0;
    if (frac > 1.0) frac = 1.0;
    if (frac < 0.0) frac = 0.0;
    int fill = (int)(frac * width);
    for (int i = 0; i < width; i++) out[i] = (i < fill) ? '#' : '.';
    out[width] = '\0';
}

static void ms_tui_prompt_line(const char *label, char *out, size_t sz) {
    printf("\n  %s: ", label);
    fflush(stdout);
    if (fgets(out, (int)sz, stdin)) ms_trim(out);
    else out[0] = '\0';
}

static void ms_run_tui(void) {
    static const char *palettes[] = { "violet", "blue", "teal", "coral", "green" };
    static const int streams_opts[] = { 1, 4, 8, 16 };
    static const int dur_opts[] = { 5, 10, 15, 20 };
    static const int chunk_opts[] = { 16, 32, 64 };

#ifndef _WIN32
    struct termios orig_term, raw_term;
    int have_tty = isatty(STDIN_FILENO);
    if (have_tty) {
        tcgetattr(STDIN_FILENO, &orig_term);
        raw_term = orig_term;
        raw_term.c_lflag &= (tcflag_t)~(ICANON | ECHO);
        raw_term.c_cc[VMIN] = 0;
        raw_term.c_cc[VTIME] = 0;
        tcsetattr(STDIN_FILENO, TCSANOW, &raw_term);
    }
#endif

    while (!g_stop) {
        char txbar[25], rxbar[25];
        ms_mutex_lock(&g_lock);
        ms_tui_bar(g_tx_mbps, txbar, 24);
        ms_tui_bar(g_rx_mbps, rxbar, 24);

        printf("\033[2J\033[H");
        printf("\033[1;35m  MaterialSpeed Server v%s [TUI]\033[0m  (%s)\n", MS_VERSION, g_cfg.platform);
        printf("  ==============================================================\n");
        printf("  Status : \033[1;32m%s\033[0m   Bind: %s:%d   Active: %d\n",
               g_listen_sock != MS_INVALID_SOCK ? "RUNNING" : "BINDING...",
               g_cfg.bind_ip, g_cfg.port, g_active_conns);
        printf("  Config : Palette=\033[1m%s\033[0m  Unit=%s  Streams=%d  Dur=%ds  Chunk=%dM\n",
               g_cfg.palette, g_cfg.default_unit, g_cfg.streams, g_cfg.duration, g_cfg.dl_chunk_mb);
        printf("  Web    : Title=\"%s\"  Badge=\"%s\"\n",
               g_cfg.title, g_cfg.badge[0] ? g_cfg.badge : "(auto)");
        printf("  --------------------------------------------------------------\n");
        printf("  TX (DL): [%s] %7.1f Mbps  (Total %.1f MB)\n", txbar, g_tx_mbps, (double)g_total_tx / 1048576.0);
        printf("  RX (UL): [%s] %7.1f Mbps  (Total %.1f MB)\n", rxbar, g_rx_mbps, (double)g_total_rx / 1048576.0);
        printf("  --------------------------------------------------------------\n");
        printf("  URLs:\n");
        ms_print_urls();
        printf("  --------------------------------------------------------------\n");
        printf("  Recent Tests (%d):\n", g_result_count);
        int show = g_result_count > 6 ? 6 : g_result_count;
        if (show == 0) {
            printf("    (no tests recorded yet)\n");
        } else {
            for (int i = 0; i < show; i++) {
                printf("    %s  %-15s  DL %7.1f  UL %7.1f Mbps  %5.1f / %.2f ms\n",
                       g_results[i].time_str, g_results[i].client_ip,
                       g_results[i].dl_mbps, g_results[i].ul_mbps,
                       g_results[i].ping_ms, g_results[i].jitter_ms);
            }
        }
        ms_mutex_unlock(&g_lock);
        printf("  ==============================================================\n");
        printf("  [c]Color [s]Streams [d]Duration [k]Chunk [u]Unit [p]Port [b]Bind [t]Badge [x]Clear [q]Quit\n");
        fflush(stdout);

        int ch = 0;
        for (int tick = 0; tick < 8 && !g_stop; tick++) {
#ifdef _WIN32
            if (_kbhit()) { ch = _getch(); break; }
#else
            unsigned char b = 0;
            if (read(STDIN_FILENO, &b, 1) == 1) { ch = b; break; }
#endif
            ms_sleep_ms(60);
        }

        if (!ch) continue;
        ch = tolower(ch);

        if (ch == 'q') { g_stop = 1; break; }
        else if (ch == 'c') {
            ms_mutex_lock(&g_lock);
            int idx = 0;
            for (int i = 0; i < 5; i++) if (strcmp(g_cfg.palette, palettes[i]) == 0) { idx = (i + 1) % 5; break; }
            ms_strlcpy(g_cfg.palette, palettes[idx], sizeof(g_cfg.palette));
            ms_mutex_unlock(&g_lock);
        } else if (ch == 's') {
            ms_mutex_lock(&g_lock);
            int idx = 0;
            for (int i = 0; i < 4; i++) if (g_cfg.streams == streams_opts[i]) { idx = (i + 1) % 4; break; }
            g_cfg.streams = streams_opts[idx];
            ms_mutex_unlock(&g_lock);
        } else if (ch == 'd') {
            ms_mutex_lock(&g_lock);
            int idx = 0;
            for (int i = 0; i < 4; i++) if (g_cfg.duration == dur_opts[i]) { idx = (i + 1) % 4; break; }
            g_cfg.duration = dur_opts[idx];
            ms_mutex_unlock(&g_lock);
        } else if (ch == 'k') {
            ms_mutex_lock(&g_lock);
            int idx = 0;
            for (int i = 0; i < 3; i++) if (g_cfg.dl_chunk_mb == chunk_opts[i]) { idx = (i + 1) % 3; break; }
            g_cfg.dl_chunk_mb = chunk_opts[idx];
            ms_mutex_unlock(&g_lock);
        } else if (ch == 'u') {
            ms_mutex_lock(&g_lock);
            ms_strlcpy(g_cfg.default_unit, strcmp(g_cfg.default_unit, "mbps") == 0 ? "mbs" : "mbps", sizeof(g_cfg.default_unit));
            ms_mutex_unlock(&g_lock);
        } else if (ch == 'x') {
            ms_mutex_lock(&g_lock);
            g_result_count = 0;
            ms_mutex_unlock(&g_lock);
        } else if (ch == 'p' || ch == 'b' || ch == 't') {
#ifndef _WIN32
            if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &orig_term);
#endif
            char buf[128];
            if (ch == 'p') {
                ms_tui_prompt_line("New port (1-65535)", buf, sizeof(buf));
                int np = atoi(buf);
                if (np >= 1 && np <= 65535) {
                    ms_mutex_lock(&g_lock);
                    g_cfg.port = np;
                    ms_mutex_unlock(&g_lock);
                    g_restart_listener = 1;
                }
            } else if (ch == 'b') {
                ms_tui_prompt_line("Bind IP (e.g. 0.0.0.0)", buf, sizeof(buf));
                if (buf[0]) {
                    ms_mutex_lock(&g_lock);
                    ms_strlcpy(g_cfg.bind_ip, buf, sizeof(g_cfg.bind_ip));
                    ms_mutex_unlock(&g_lock);
                    g_restart_listener = 1;
                }
            } else if (ch == 't') {
                ms_tui_prompt_line("Custom web badge (empty = auto)", buf, sizeof(buf));
                ms_mutex_lock(&g_lock);
                ms_strlcpy(g_cfg.badge, buf, sizeof(g_cfg.badge));
                ms_mutex_unlock(&g_lock);
            }
#ifndef _WIN32
            if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &raw_term);
#endif
        }
    }

#ifndef _WIN32
    if (have_tty) tcsetattr(STDIN_FILENO, TCSANOW, &orig_term);
#endif
}

/* ---------- SIGNALS & MAIN ---------- */
static void ms_on_sig(int sig) {
#ifndef _WIN32
    if (sig == SIGHUP) { g_reload_cfg = 1; return; }
#endif
    (void)sig;
    g_stop = 1;
}

static void ms_usage(const char *prog) {
    printf(
        "MaterialSpeed Server v%s\n"
        "Usage: %s [options]\n"
        "  -b, --bind <ip>        Bind address (default: 0.0.0.0)\n"
        "  -p, --port <port>      Listen port (default: 8989)\n"
        "  -c, --config <file>    Config file (SIGHUP reloads)\n"
        "  --palette <name>       violet|blue|teal|coral|green\n"
        "  --title <text>         Web page title\n"
        "  --badge <text>         Custom web server badge\n"
        "  --unit <mbps|mbs>      Default web unit\n"
        "  --streams <n>          Parallel streams (1-32, default: 8)\n"
        "  --duration <sec>       Phase duration seconds (default: 10)\n"
        "  --chunk <mb>           Download chunk MB (default: 32)\n"
        "  --platform <name>      Platform label (default: %s)\n"
        "  --tui                  Interactive terminal UI\n"
        "  -q, --quiet            Minimal stdout logging\n"
        "  -h, --help             Show this help\n",
        MS_VERSION, prog, MS_PLATFORM_NAME);
}

int main(int argc, char **argv) {
#ifdef _WIN32
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) {
        fprintf(stderr, "WSAStartup failed\n");
        return 1;
    }
#else
    signal(SIGPIPE, SIG_IGN);
    signal(SIGHUP, ms_on_sig);
#endif
    signal(SIGINT, ms_on_sig);
    signal(SIGTERM, ms_on_sig);

    ms_mutex_init(&g_lock);
    memset(&g_cfg, 0, sizeof(g_cfg));
    ms_strlcpy(g_cfg.bind_ip, "0.0.0.0", sizeof(g_cfg.bind_ip));
    g_cfg.port = 8989;
    ms_strlcpy(g_cfg.palette, "violet", sizeof(g_cfg.palette));
    ms_strlcpy(g_cfg.title, "MaterialSpeed", sizeof(g_cfg.title));
    ms_strlcpy(g_cfg.default_unit, "mbps", sizeof(g_cfg.default_unit));
    ms_strlcpy(g_cfg.platform, MS_PLATFORM_NAME, sizeof(g_cfg.platform));
    g_cfg.streams = 8;
    g_cfg.duration = 10;
    g_cfg.dl_chunk_mb = 32;

    if (gethostname(g_cfg.hostname, sizeof(g_cfg.hostname) - 1) != 0)
        ms_strlcpy(g_cfg.hostname, "router", sizeof(g_cfg.hostname));

    /* Pre-scan --config so CLI flags override file values */
    for (int i = 1; i < argc; i++) {
        if ((strcmp(argv[i], "-c") == 0 || strcmp(argv[i], "--config") == 0) && i + 1 < argc) {
            ms_strlcpy(g_cfg.config_path, argv[++i], sizeof(g_cfg.config_path));
            ms_load_config_file(g_cfg.config_path);
        }
    }

    for (int i = 1; i < argc; i++) {
        const char *a = argv[i];
        if ((strcmp(a, "-b") == 0 || strcmp(a, "--bind") == 0) && i + 1 < argc)
            ms_strlcpy(g_cfg.bind_ip, argv[++i], sizeof(g_cfg.bind_ip));
        else if ((strcmp(a, "-p") == 0 || strcmp(a, "--port") == 0) && i + 1 < argc)
            g_cfg.port = atoi(argv[++i]);
        else if ((strcmp(a, "-c") == 0 || strcmp(a, "--config") == 0) && i + 1 < argc)
            i++;
        else if (strcmp(a, "--palette") == 0 && i + 1 < argc)
            ms_strlcpy(g_cfg.palette, argv[++i], sizeof(g_cfg.palette));
        else if (strcmp(a, "--title") == 0 && i + 1 < argc)
            ms_strlcpy(g_cfg.title, argv[++i], sizeof(g_cfg.title));
        else if (strcmp(a, "--badge") == 0 && i + 1 < argc)
            ms_strlcpy(g_cfg.badge, argv[++i], sizeof(g_cfg.badge));
        else if (strcmp(a, "--unit") == 0 && i + 1 < argc)
            ms_strlcpy(g_cfg.default_unit, argv[++i], sizeof(g_cfg.default_unit));
        else if (strcmp(a, "--streams") == 0 && i + 1 < argc)
            g_cfg.streams = atoi(argv[++i]);
        else if (strcmp(a, "--duration") == 0 && i + 1 < argc)
            g_cfg.duration = atoi(argv[++i]);
        else if (strcmp(a, "--chunk") == 0 && i + 1 < argc)
            g_cfg.dl_chunk_mb = atoi(argv[++i]);
        else if (strcmp(a, "--platform") == 0 && i + 1 < argc)
            ms_strlcpy(g_cfg.platform, argv[++i], sizeof(g_cfg.platform));
        else if (strcmp(a, "--tui") == 0)
            g_cfg.tui_mode = 1;
        else if (strcmp(a, "-q") == 0 || strcmp(a, "--quiet") == 0)
            g_cfg.quiet = 1;
        else if (strcmp(a, "-h") == 0 || strcmp(a, "--help") == 0) {
            ms_usage(argv[0]);
            return 0;
        }
    }

    ms_init_rand_buffer();

    /* Start stats & accept threads */
#ifdef _WIN32
    HANDLE hStats = CreateThread(NULL, 0, ms_stats_thread, NULL, 0, NULL);
    HANDLE hAccept = CreateThread(NULL, 0, ms_accept_thread, NULL, 0, NULL);
#else
    pthread_t hStats, hAccept;
    pthread_create(&hStats, NULL, ms_stats_thread, NULL);
    pthread_create(&hAccept, NULL, ms_accept_thread, NULL);
#endif

    ms_sleep_ms(120);

    if (g_cfg.tui_mode) {
        ms_run_tui();
    } else {
        if (!g_cfg.quiet) {
            printf("MaterialSpeed v%s (%s) listening on %s:%d\n",
                   MS_VERSION, g_cfg.platform, g_cfg.bind_ip, g_cfg.port);
            ms_print_urls();
            fflush(stdout);
        }
        while (!g_stop) ms_sleep_ms(200);
    }

    g_stop = 1;
#ifdef _WIN32
    if (hAccept) { WaitForSingleObject(hAccept, 1500); CloseHandle(hAccept); }
    if (hStats)  { WaitForSingleObject(hStats, 1500);  CloseHandle(hStats); }
    WSACleanup();
#else
    pthread_join(hAccept, NULL);
    pthread_join(hStats, NULL);
#endif
    free(g_rand_buf);
    return 0;
}
