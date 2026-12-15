// SPDX-License-Identifier: MIT
// One private stdin/stdout channel. No socket, general file access or command execution.
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include "amcp_uapi.h"

_Static_assert(sizeof(struct amcp_frame) == 192, "ABI size");
_Static_assert(sizeof(struct amcp_state) == 32, "state size");

static int emit(const void *data, size_t size)
{
    const unsigned char *p = data;
    while (size) {
        ssize_t n = write(STDOUT_FILENO, p, size);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        p += n;
        size -= n;
    }
    return 0;
}

static int snapshot(int fd, struct amcp_state *sample)
{
    ssize_t n;
    do {
        n = read(fd, sample, sizeof(*sample));
    } while (n < 0 && errno == EINTR);
    return n == sizeof(*sample) && sample->magic == AMCP_STATE_MAGIC ? 0 : -1;
}

// Does not open a command channel, send a ping or increase any counter.
static int report(int fd)
{
    struct amcp_state s;
    char line[192];
    if (snapshot(fd, &s)) return 8;
    int n = snprintf(line, sizeof(line),
        "{\"channels\":%u,\"sequence\":%llu,\"accepted\":%llu,\"rejected\":%llu}\n",
        s.channels, (unsigned long long)s.sequence, (unsigned long long)s.accepted,
        (unsigned long long)s.rejected);
    if (n <= 0 || (size_t)n >= sizeof(line) || emit(line, (size_t)n)) return 7;
    return 0;
}

static int receive(struct amcp_frame *frame)
{
    unsigned char *p = (unsigned char *)frame;
    size_t used = 0;
    while (used < sizeof(*frame)) {
        ssize_t n = read(STDIN_FILENO, p + used, sizeof(*frame) - used);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return !n && !used ? 0 : -1;
        used += n;
    }
    return frame->abi == AMCP_ABI && frame->op <= AMCP_BACK ? 1 : -1;
}

// Keep the v1 command protocol intact. Stream mode is explicitly negotiated.
static int await_command(int state_fd)
{
    struct pollfd fds[] = {{STDIN_FILENO, POLLIN, 0}, {state_fd, POLLIN, 0}};
    for (;;) {
        if (poll(fds, 2, -1) < 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        if (fds[1].revents & POLLIN) {
            struct amcp_state sample;
            unsigned char packet[sizeof(struct amcp_frame)] = {0};
            if (snapshot(state_fd, &sample)) return -1;
            memcpy(packet, &sample, sizeof(sample));
            if (emit(packet, sizeof(packet))) return -1;
        }
        if (fds[0].revents) return 0;
        if (fds[1].revents & (POLLERR | POLLHUP | POLLNVAL)) return -1;
    }
}

int main(int argc, char **argv)
{
    int ping = argc == 2 && !strcmp(argv[1], "--ping");
    int stream = argc == 2 && !strcmp(argv[1], "--stream");
    int inspect = argc == 2 && !strcmp(argv[1], "--status");
    if (getuid() != 0 || (argc != 1 && !ping && !stream && !inspect)) return 2;
    int mode = inspect ? O_RDONLY | O_NONBLOCK : O_RDWR;
    int fd = open("/dev/amcp_broker", mode | O_NOFOLLOW | O_CLOEXEC);
    struct stat st;
    if (fd < 0 || fstat(fd, &st) || !S_ISCHR(st.st_mode) || st.st_uid || (st.st_mode & 0077))
        return 3;

    if (inspect) return report(fd);
    int status = -1;
    if (stream) {
        status = open("/dev/amcp_broker", O_RDONLY | O_NONBLOCK | O_NOFOLLOW | O_CLOEXEC);
        if (status >= 0) {
            struct stat watch;
            if (fstat(status, &watch) || !S_ISCHR(watch.st_mode) || watch.st_rdev != st.st_rdev ||
                    watch.st_uid || (watch.st_mode & 0077)) return 3;
        } else if (errno != EACCES) return 3; // v1 driver permits only O_RDWR
    }
    for (;;) {
        if (status >= 0 && await_command(status)) return 8;
        struct amcp_frame f = { .abi = AMCP_ABI, .op = AMCP_PING };
        if (!ping) {
            int result = receive(&f);
            if (result <= 0) return result ? 4 : 0;
        }
        unsigned op = f.op;
        // Only transport reads may be retried. Never replay a command.
        ssize_t n = write(fd, &f, sizeof(f));
        if (n < 0) {
            if (ping) return 5;
            memset(&f, 0, sizeof(f));
        } else {
            if (n != sizeof(f)) return 5;
            do {
                n = read(fd, &f, sizeof(f));
            } while (n < 0 && errno == EINTR);
            if (n != sizeof(f)) return 5;
            if (f.abi != AMCP_ABI || f.op != op) return 6;
        }
        if (ping) return 0;
        if (emit(&f, sizeof(f))) return 7;
    }
}
