// SPDX-License-Identifier: GPL-2.0-only
/* Android MCP foreground control. State belongs to one open broker file. */
#include <linux/ktime.h>
#include <linux/module.h>
#include <linux/random.h>
#include <linux/string.h>
#include "amcp_internal.h"

#define AMCP_TTL_MS 45000

static bool valid_revision(const struct amcp_frame *frame)
{
	size_t i;

	for (i = 0; i < sizeof(frame->revision); i++) {
		u8 c = frame->revision[i];

		if (!c)
			return i && !memchr_inv(frame->revision + i, 0,
					      sizeof(frame->revision) - i);
		if (!(c >= 'a' && c <= 'f') && !(c >= '0' && c <= '9') &&
		    c != '.' && c != '-')
			return false;
	}
	return false;
}

/* The broker serializes transitions. Only a successful read may arm a step. */
int amcp_route(struct amcp_session *s, struct amcp_frame *f)
{
	struct amcp_frame *page = &s->page;
	u64 now = ktime_to_ms(ktime_get_boottime());

	if (f->abi != AMCP_ABI)
		return -EPROTO;
	if (f->op == AMCP_PING)
		return 0;
	/* A new observation always retires the previous page, even if the
	 * replacement is incomplete and cannot start a new step.
	 */
	if (f->op == AMCP_SCREEN)
		memzero_explicit(s, sizeof(*s));
	if (f->op > AMCP_BACK || !memchr_inv(f->scope, 0, sizeof(f->scope)))
		return -EINVAL;
	if (f->op == AMCP_SCREEN) {
		if (!f->observed_ms)
			return -EINVAL;
		s->started_ms = now;
		page->op = AMCP_SCREEN;
		page->observed_ms = f->observed_ms;
		memcpy(page->scope, f->scope, sizeof(page->scope));
		return 0;
	}
	if (!page->op || now - s->started_ms >= AMCP_TTL_MS) {
		memzero_explicit(s, sizeof(*s));
		return -ESTALE;
	}
	if (memcmp(page->scope, f->scope, sizeof(f->scope)))
		return -EACCES;
	if (f->op == AMCP_PRESENT) {
		if (page->op != AMCP_SCREEN || !valid_revision(f))
			return -EINVAL;
		page->op = AMCP_PRESENT;
		memcpy(page->revision, f->revision, sizeof(page->revision));
		get_random_bytes(page->ticket, sizeof(page->ticket));
		memcpy(f->ticket, page->ticket, sizeof(f->ticket));
		memzero_explicit(f->revision, sizeof(f->revision));
		return 0;
	}
	if (page->op != AMCP_PRESENT ||
	    memcmp(page->ticket, f->ticket, sizeof(f->ticket)))
		return -ESTALE;

	/* Consume before replying, even if the Android action later times out. */
	memcpy(f->revision, page->revision, sizeof(f->revision));
	f->observed_ms = page->observed_ms;
	memzero_explicit(s, sizeof(*s));
	return 0;
}
EXPORT_SYMBOL_GPL(amcp_route);

MODULE_DESCRIPTION("Android MCP foreground session and one-step control");
MODULE_LICENSE("GPL");
