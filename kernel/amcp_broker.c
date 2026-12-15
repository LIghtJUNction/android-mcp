// SPDX-License-Identifier: GPL-2.0-only
/* Synchronous commands and a separate, coalescing, read-only status stream. */
#include <linux/fs.h>
#include <linux/miscdevice.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/slab.h>
#include <linux/poll.h>
#include <linux/uaccess.h>
#include "amcp_internal.h"

static DECLARE_WAIT_QUEUE_HEAD(events);
static DEFINE_MUTEX(state_lock);
static struct amcp_state state = { .magic = AMCP_STATE_MAGIC, .sequence = 1 };

struct amcp_reader {
	struct mutex lock;
	u64 seen;
};

static void update_state(int delta, bool success)
{
	mutex_lock(&state_lock);
	state.sequence++;
	if (delta)
		state.channels += delta;
	else if (success)
		state.accepted++;
	else
		state.rejected++;
	mutex_unlock(&state_lock);
	wake_up_interruptible(&events);
}

static __poll_t amcp_poll(struct file *file, poll_table *wait)
{
	struct amcp_reader *r = file->private_data;
	__poll_t result = 0;

	if (file->f_mode & FMODE_WRITE)
		return EPOLLERR;
	poll_wait(file, &events, wait);
	mutex_lock(&state_lock);
	if (r->seen != state.sequence)
		result = EPOLLIN | EPOLLRDNORM;
	mutex_unlock(&state_lock);
	return result;
}

/* A slow observer gets the latest snapshot. Sequence gaps are intentional. */
static ssize_t read_state(struct amcp_reader *r, char __user *buf, size_t len)
{
	struct amcp_state sample;
	ssize_t result;

	if (len != sizeof(sample))
		return -EMSGSIZE;
	mutex_lock(&r->lock);
	mutex_lock(&state_lock);
	sample = state;
	mutex_unlock(&state_lock);
	if (sample.sequence == r->seen)
		result = -EAGAIN;
	else if (copy_to_user(buf, &sample, sizeof(sample)))
		result = -EFAULT;
	else {
		mutex_lock(&state_lock);
		r->seen = sample.sequence;
		mutex_unlock(&state_lock);
		result = sizeof(sample);
	}
	mutex_unlock(&r->lock);
	return result;
}

struct amcp_channel {
	struct mutex lock;
	struct amcp_session session;
	struct amcp_frame reply;
	bool pending;
};

static int amcp_open(struct inode *inode, struct file *file)
{
	struct amcp_channel *c;

	BUILD_BUG_ON(sizeof(struct amcp_frame) != 192);
	BUILD_BUG_ON(offsetof(struct amcp_frame, ticket) != 48);
	BUILD_BUG_ON(offsetof(struct amcp_frame, revision) != 64);
	BUILD_BUG_ON(sizeof(struct amcp_state) != 32);
	BUILD_BUG_ON(offsetof(struct amcp_state, sequence) != 8);
	if ((file->f_mode & (FMODE_READ | FMODE_WRITE)) == FMODE_READ) {
		struct amcp_reader *r = kzalloc(sizeof(*r), GFP_KERNEL);

		if (!r)
			return -ENOMEM;
		mutex_init(&r->lock);
		file->private_data = r;
		return nonseekable_open(inode, file);
	}
	if ((file->f_mode & (FMODE_READ | FMODE_WRITE)) !=
	    (FMODE_READ | FMODE_WRITE))
		return -EACCES;
	c = kzalloc(sizeof(*c), GFP_KERNEL);
	if (!c)
		return -ENOMEM;
	mutex_init(&c->lock);
	file->private_data = c;
	update_state(1, true);
	return nonseekable_open(inode, file);
}

static int amcp_close(struct inode *inode, struct file *file)
{
	struct amcp_channel *c = file->private_data;

	if (!(file->f_mode & FMODE_WRITE)) {
		kfree(file->private_data);
		return 0;
	}
	update_state(-1, true);
	memzero_explicit(c, sizeof(*c));
	kfree(c);
	return 0;
}

static ssize_t amcp_write(struct file *file, const char __user *buf,
			  size_t count, loff_t *pos)
{
	struct amcp_channel *c = file->private_data;
	struct amcp_frame f;
	int ret;

	if (count != sizeof(f))
		return -EMSGSIZE;
	if (copy_from_user(&f, buf, sizeof(f))) {
		memzero_explicit(&f, sizeof(f));
		return -EFAULT;
	}
	mutex_lock(&c->lock);
	ret = c->pending ? -EBUSY : amcp_route(&c->session, &f);
	if (!ret) {
		c->reply = f;
		c->pending = true;
	}
	/* Publish the count before making the reply available to readers. */
	update_state(0, !ret);
	mutex_unlock(&c->lock);
	memzero_explicit(&f, sizeof(f));
	return ret ? ret : (ssize_t)count;
}

static ssize_t amcp_read(struct file *file, char __user *buf,
			 size_t count, loff_t *pos)
{
	struct amcp_channel *c = file->private_data;
	ssize_t result;

	if (!(file->f_mode & FMODE_WRITE))
		return read_state(file->private_data, buf, count);
	if (count != sizeof(c->reply))
		return -EMSGSIZE;

	/* A failed copy must not consume the reply or run the transition again.
	 * Only this channel is locked. Other channels and observers stay live.
	 */
	mutex_lock(&c->lock);
	if (!c->pending)
		result = -EAGAIN;
	else if (copy_to_user(buf, &c->reply, sizeof(c->reply)))
		result = -EFAULT;
	else {
		memzero_explicit(&c->reply, sizeof(c->reply));
		c->pending = false;
		result = count;
	}
	mutex_unlock(&c->lock);
	return result;
}

static const struct file_operations amcp_ops = {
	.owner = THIS_MODULE,
	.open = amcp_open,
	.release = amcp_close,
	.write = amcp_write,
	.poll = amcp_poll,
	.read = amcp_read,
};

static struct miscdevice amcp_device = {
	.minor = MISC_DYNAMIC_MINOR,
	.name = "amcp_broker",
	.fops = &amcp_ops,
	.mode = 0600,
};
module_misc_device(amcp_device);
MODULE_DESCRIPTION("Android MCP visible foreground command broker");
MODULE_LICENSE("GPL");
