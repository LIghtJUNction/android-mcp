# SPDX-License-Identifier: GPL-2.0-only
ifneq ($(KERNELRELEASE),)
obj-m += amcp_session.o amcp_broker.o
else
KERNEL_SRC ?= /lib/modules/$(shell uname -r)/build
M ?= $(CURDIR)
.PHONY: modules modules_install clean
modules modules_install clean:
	$(MAKE) -C "$(KERNEL_SRC)" M="$(M)" $@
endif
