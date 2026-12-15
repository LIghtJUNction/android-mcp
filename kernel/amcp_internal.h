/* SPDX-License-Identifier: GPL-2.0-only */
#ifndef AMCP_INTERNAL_H
#define AMCP_INTERNAL_H

#include "amcp_uapi.h"

#ifdef __KERNEL__
#include <asm/page.h>
#include <linux/module.h>

#define AMCP_VERSION "1.2.0"
MODULE_VERSION(AMCP_VERSION);
MODULE_INFO(amcp_abi, __stringify(AMCP_ABI));
MODULE_INFO(amcp_page_shift, __stringify(PAGE_SHIFT));
#endif

struct amcp_session {
	struct amcp_frame page;
	__u64 started_ms;
};

int amcp_route(struct amcp_session *session, struct amcp_frame *frame);

#endif
