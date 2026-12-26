#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <ctype.h>
#include <arpa/inet.h>
#include <netinet/in.h>
#include <netinet/ip.h>
#include <netinet/udp.h>
#include <netinet/tcp.h>
#include <net/if.h>
#include <sys/socket.h>
#include <sys/ioctl.h>
#include <linux/if_packet.h>
#include <linux/if_ether.h>

static volatile sig_atomic_t running = 1;

static void handle_sig(int sig) {
    (void)sig;
    running = 0;
}

static int is_valid_domain_char(unsigned char c) {
    return (isalnum(c) || c == '-' || c == '.' || c == '_');
}

static void parse_dns(const unsigned char *payload, int len) {
    if (len < 12) return;
    // Check QR bit == 0 (query)
    if ((payload[2] & 0x80) != 0) return;

    int pos = 12;
    char domain[256];
    int dpos = 0;

    while (pos < len) {
        unsigned char label_len = payload[pos++];
        if (label_len == 0) break;
        if (label_len > 63 || pos + label_len > len) return;
        if (dpos > 0 && dpos < (int)sizeof(domain) - 1) {
            domain[dpos++] = '.';
        }
        for (int i = 0; i < label_len && dpos < (int)sizeof(domain) - 1; i++) {
            unsigned char c = payload[pos++];
            if (!is_valid_domain_char(c)) return;
            domain[dpos++] = (char)tolower(c);
        }
    }
    domain[dpos] = '\0';
    if (dpos >= 3 && strchr(domain, '.') != NULL) {
        printf("DNS|%s\n", domain);
        fflush(stdout);
    }
}

static void parse_tls_sni(const unsigned char *payload, int len) {
    // TLS Handshake (0x16), Version 0x03xx, ClientHello (0x01)
    if (len < 43) return;
    if (payload[0] != 0x16 || payload[1] != 0x03) return;
    if (payload[5] != 0x01) return;

    int pos = 5 + 1 + 3 + 2 + 32; // Record(5) + Type(1) + Len(3) + Ver(2) + Random(32)
    if (pos >= len) return;

    // Session ID
    int sid_len = payload[pos++];
    pos += sid_len;
    if (pos + 2 > len) return;

    // Cipher Suites
    int cs_len = (payload[pos] << 8) | payload[pos + 1];
    pos += 2 + cs_len;
    if (pos + 1 > len) return;

    // Compression Methods
    int comp_len = payload[pos++];
    pos += comp_len;
    if (pos + 2 > len) return;

    // Extensions
    int ext_total_len = (payload[pos] << 8) | payload[pos + 1];
    pos += 2;
    int ext_end = pos + ext_total_len;
    if (ext_end > len) ext_end = len;

    while (pos + 4 <= ext_end) {
        int ext_type = (payload[pos] << 8) | payload[pos + 1];
        int ext_len = (payload[pos + 2] << 8) | payload[pos + 3];
        pos += 4;
        if (pos + ext_len > ext_end) break;

        // Server Name Indication (SNI) == 0x0000
        if (ext_type == 0x0000 && ext_len >= 5) {
            int sni_pos = pos + 2; // Skip list length
            while (sni_pos + 3 <= pos + ext_len) {
                int name_type = payload[sni_pos++];
                int name_len = (payload[sni_pos] << 8) | payload[sni_pos + 1];
                sni_pos += 2;
                if (name_type == 0 && name_len > 0 && name_len < 255 && sni_pos + name_len <= pos + ext_len) {
                    char domain[256];
                    int ok = 1;
                    for (int i = 0; i < name_len; i++) {
                        unsigned char c = payload[sni_pos + i];
                        if (!is_valid_domain_char(c)) { ok = 0; break; }
                        domain[i] = (char)tolower(c);
                    }
                    domain[name_len] = '\0';
                    if (ok && name_len >= 3 && strchr(domain, '.') != NULL) {
                        printf("SNI|%s\n", domain);
                        fflush(stdout);
                        return;
                    }
                }
                sni_pos += name_len;
            }
        }
        pos += ext_len;
    }
}

int main(int argc, char *argv[]) {
    if (argc < 3) {
        fprintf(stderr, "Usage: %s <interface> <target_ip>\n", argv[0]);
        return 1;
    }

    const char *iface = argv[1];
    struct in_addr target_addr;
    if (inet_pton(AF_INET, argv[2], &target_addr) != 1) {
        fprintf(stderr, "Invalid target IP: %s\n", argv[2]);
        return 1;
    }

    signal(SIGTERM, handle_sig);
    signal(SIGINT, handle_sig);

    int sock = socket(AF_PACKET, SOCK_RAW, htons(ETH_P_IP));
    if (sock < 0) {
        perror("socket");
        return 1;
    }

    struct ifreq ifr;
    memset(&ifr, 0, sizeof(ifr));
    strncpy(ifr.ifr_name, iface, IFNAMSIZ - 1);
    if (ioctl(sock, SIOCGIFINDEX, &ifr) < 0) {
        perror("SIOCGIFINDEX");
        close(sock);
        return 1;
    }

    struct sockaddr_ll sll;
    memset(&sll, 0, sizeof(sll));
    sll.sll_family = AF_PACKET;
    sll.sll_ifindex = ifr.ifr_ifindex;
    sll.sll_protocol = htons(ETH_P_IP);
    if (bind(sock, (struct sockaddr *)&sll, sizeof(sll)) < 0) {
        perror("bind");
        close(sock);
        return 1;
    }

    unsigned char buf[65536];
    while (running) {
        ssize_t n = recvfrom(sock, buf, sizeof(buf), 0, NULL, NULL);
        if (n <= (ssize_t)(sizeof(struct ethhdr) + sizeof(struct iphdr))) continue;

        struct ethhdr *eth = (struct ethhdr *)buf;
        if (ntohs(eth->h_proto) != ETH_P_IP) continue;

        struct iphdr *ip = (struct iphdr *)(buf + sizeof(struct ethhdr));
        int ip_hdr_len = ip->ihl * 4;
        if (ip_hdr_len < 20) continue;

        // Sadece hedef cihazdan çıkan paketleri dinle
        if (ip->saddr != target_addr.s_addr) continue;

        unsigned char *l4 = buf + sizeof(struct ethhdr) + ip_hdr_len;
        int l4_len = (int)n - (int)sizeof(struct ethhdr) - ip_hdr_len;

        if (ip->protocol == IPPROTO_UDP && l4_len > (int)sizeof(struct udphdr)) {
            struct udphdr *udp = (struct udphdr *)l4;
            if (ntohs(udp->dest) == 53) {
                parse_dns(l4 + sizeof(struct udphdr), l4_len - (int)sizeof(struct udphdr));
            }
        } else if (ip->protocol == IPPROTO_TCP && l4_len > (int)sizeof(struct tcphdr)) {
            struct tcphdr *tcp = (struct tcphdr *)l4;
            int tcp_hdr_len = tcp->doff * 4;
            if (tcp_hdr_len >= 20 && l4_len > tcp_hdr_len) {
                if (ntohs(tcp->dest) == 443) {
                    parse_tls_sni(l4 + tcp_hdr_len, l4_len - tcp_hdr_len);
                }
            }
        }
    }

    close(sock);
    return 0;
}
