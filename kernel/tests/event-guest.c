// SPDX-License-Identifier: MIT
// Disposable VM only. Run as init with no block devices or network.
#define _GNU_SOURCE
#include <stdio.h>
#include <fcntl.h>
#include <unistd.h>
#include <errno.h>
#include <poll.h>
#include <string.h>
#include <sys/mount.h>
#include <sys/reboot.h>
#include <sys/syscall.h>
#include <sys/wait.h>
#include "amcp_uapi.h"
#define OK(c)                                                                                      \
    do {                                                                                           \
        if (!(c)) {                                                                                \
            printf("FAIL line %d errno %d\n", __LINE__, errno);                                    \
            goto done;                                                                             \
        }                                                                                          \
    } while (0)
static int load(const char *name)
{
    int fd = open(name, O_RDONLY);
    int rc = syscall(SYS_finit_module, fd, "", 0);
    close(fd);
    return rc;
}
static int available(int fd, int ms)
{
    struct pollfd f = {fd, POLLIN, 0};
    return poll(&f, 1, ms) == 1 && (f.revents & POLLIN);
}
// Invoking --status must not manufacture a channel event or a ping.
static int status_matches(const struct amcp_state *state)
{
    int out[2], status;
    char line[192], expected[192];
    if (pipe(out))
        return 0;
    pid_t child = fork();
    if (child < 0)
        return 0;
    if (!child) {
        close(out[0]);
        if (dup2(out[1], STDOUT_FILENO) < 0)
            _exit(8);
        close(out[1]);
        execl("/bridge", "bridge", "--status", NULL);
        _exit(9);
    }
    close(out[1]);
    int len = snprintf(expected, sizeof(expected),
                       "{\"channels\":%u,\"sequence\":%llu,\"accepted\":%llu,\"rejected\":%llu}\n",
                       state->channels, (unsigned long long)state->sequence,
                       (unsigned long long)state->accepted, (unsigned long long)state->rejected);
    ssize_t n = read(out[0], line, sizeof(line));
    close(out[0]);
    return waitpid(child, &status, 0) == child && status == 0 && n > 0 && n == len &&
           !memcmp(line, expected, n);
}

// Only synthetic frames are exchanged. There is no Android input producer.
static int ready_page(int fd, struct amcp_frame *frame)
{
    *frame =
        (struct amcp_frame){.abi = AMCP_ABI, .op = AMCP_SCREEN, .observed_ms = 123, .scope = {1}};
    if (write(fd, frame, sizeof(*frame)) != sizeof(*frame) ||
        read(fd, frame, sizeof(*frame)) != sizeof(*frame))
        return 0;
    frame->op = AMCP_PRESENT;
    memcpy(frame->revision, "a1-23", 6);
    return write(fd, frame, sizeof(*frame)) == sizeof(*frame) &&
           read(fd, frame, sizeof(*frame)) == sizeof(*frame) && frame->revision[0] == 0;
}

int main(void)
{
    if (getpid() != 1)
        return 10;
    setbuf(stdout, NULL);
    OK(mount("devtmpfs", "/dev", "devtmpfs", 0, NULL) == 0);
    OK(load("/amcp_session.ko") == 0);
    OK(load("/amcp_broker.ko") == 0);
    const char *dev = "/dev/amcp_broker";
    int a = open(dev, O_RDONLY | O_NONBLOCK), b = open(dev, O_RDONLY);
    struct amcp_state state = {0}, other = {0};
    struct amcp_frame msg = {.abi = 1}, reply;
    OK(a >= 0 && b >= 0 && available(a, 2000));
    OK(read(a, &state, 32) == 32 && state.magic == AMCP_STATE_MAGIC && state.channels == 0);
    OK(read(a, &state, 32) < 0 && errno == EAGAIN && !available(a, 30));
    OK(read(b, &other, 32) == 32 && other.sequence == state.sequence);
    OK(status_matches(&state) && !available(a, 10) && !available(b, 10));
    OK(write(a, &msg, sizeof(msg)) < 0);
    OK(read(a, &reply, sizeof(reply)) < 0 && errno == EMSGSIZE);
    int fd = open(dev, O_RDWR);
    OK(fd >= 0 && available(a, 1000) && available(b, 1000));
    OK(read(a, &state, 32) == 32 && state.channels == 1);
    OK(status_matches(&state) && !available(a, 10));
    OK(write(fd, &msg, 192) == 192);
    OK(read(fd, &reply, 32) < 0 && errno == EMSGSIZE);
    OK(write(fd, &msg, 192) < 0 && errno == EBUSY);
    OK(read(fd, &reply, 192) == 192 && reply.abi == 1);
    OK(read(fd, &reply, 192) < 0 && errno == EAGAIN);
    msg.abi = 42;
    OK(write(fd, &msg, 192) < 0 && errno == EPROTO);
    close(fd);
    OK(read(a, &state, 32) == 32 && state.channels == 0 && state.accepted == 1 &&
       state.rejected == 2);
    OK(read(b, &other, 32) == 32 && other.sequence == state.sequence && !available(a, 10));
    OK(status_matches(&state) && !available(a, 10));
    puts("AMCP_VM_STATUS_PASS");
    fd = open(dev, O_RDWR | O_CLOEXEC);
    struct amcp_frame step;
    OK(fd >= 0 && ready_page(fd, &step));
    step.op = AMCP_BACK;
    OK(write(fd, &step, 192) == 192 && read(fd, &reply, 192) == 192);
    OK(reply.observed_ms == 123 && !memcmp(reply.revision, "a1-23", 6));
    OK(write(fd, &step, 192) < 0 && errno == ESTALE);
    OK(ready_page(fd, &step));
    struct amcp_frame incomplete = {.abi = AMCP_ABI, .op = AMCP_SCREEN};
    OK(write(fd, &incomplete, 192) < 0 && errno == EINVAL);
    step.op = AMCP_BACK;
    OK(write(fd, &step, 192) < 0 && errno == ESTALE);
    close(fd);
    OK(read(a, &state, 32) == 32 && state.channels == 0 && state.accepted == 6 &&
       state.rejected == 5);
    puts("AMCP_VM_TRANSITIONS_PASS");
    int in[2], out[2];
    OK(pipe(in) == 0 && pipe(out) == 0);
    pid_t child = fork();
    OK(child >= 0);
    if (!child) {
        close(a);
        close(b);
        close(in[1]);
        close(out[0]);
        dup2(in[0], 0);
        dup2(out[1], 1);
        execl("/bridge", "bridge", "--stream", NULL);
        _exit(9);
    }
    close(in[0]);
    close(out[1]);
    OK(available(out[0], 2000) && read(out[0], &reply, 192) == 192 &&
       reply.abi == AMCP_STATE_MAGIC);
    msg.abi = 1;
    OK(write(in[1], &msg, 192) == 192 && available(out[0], 2000) &&
       read(out[0], &reply, 192) == 192 && reply.abi == 1);
    OK(available(out[0], 2000) && read(out[0], &reply, 192) == 192 &&
       reply.abi == AMCP_STATE_MAGIC);
    // A separate command channel wakes the blocked bridge with no stdin request.
    fd = open(dev, O_RDWR);
    OK(fd >= 0 && available(out[0], 2000) && read(out[0], &reply, 192) == 192 &&
       reply.abi == AMCP_STATE_MAGIC && reply.op == 2);
    close(fd);
    close(in[1]);
    int status;
    OK(waitpid(child, &status, 0) == child && status == 0);
    puts("AMCP_VM_EVENTS_PASS");
done:
    reboot(RB_POWER_OFF);
    return 1;
}
