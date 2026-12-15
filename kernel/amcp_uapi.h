/* SPDX-License-Identifier: GPL-2.0 WITH Linux-syscall-note */
#ifndef AMCP_UAPI_H
#define AMCP_UAPI_H

#include <linux/types.h>

#define AMCP_ABI 1

/*
 * O_RDONLY: read one 32-byte snapshot, then poll for a sequence change.
 * Each open file has its own cursor. Slow readers receive the latest totals.
 * A channel is an O_RDWR open. Accepted/rejected count complete frames that
 * reached the broker, including pings, not actions performed by Android.
 * No command data, display IDs or app identity are included.
 */
#define AMCP_STATE_MAGIC 0x41535431u
struct amcp_state {
	__u32 magic;
	__u32 channels;
	__u64 sequence;
	__u64 accepted;
	__u64 rejected;
};
enum amcp_op {
	AMCP_PING, AMCP_SCREEN, AMCP_PRESENT, AMCP_CLICK,
	AMCP_INPUT, AMCP_SCROLL, AMCP_BACK
};

/*
 * O_RDWR: write a 192-byte request, read a 192-byte reply on success.
 * Only one reply may be outstanding per open. No reply on a rejected write.
 * Native byte order. No pointers, text input, screen data or process IDs.
 */
struct amcp_frame {
	__u32 abi;
	__u32 op;
	__u64 observed_ms;
	__u8 scope[32];
	__u8 ticket[16];
	__u8 revision[128];
};

#endif
