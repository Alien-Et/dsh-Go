/*
 * dsh-chroot: minimal root-side chroot launcher for DSH Go.
 *
 * usage: libdsh-chroot.so <rootfs> <uid> [--bind src[:dst]]... -- <cmd> [args...]
 *
 * Runs as root (invoked through `su`), takes a private mount namespace, binds the
 * Android directories the guest needs into the rootfs, chroots, drops to the app
 * uid so files stay app-owned and the app can still signal the engine, then execs.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <grp.h>
#include <limits.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/mount.h>
#include <sys/stat.h>

static void make_dirs(const char *path) {
    char tmp[PATH_MAX];
    snprintf(tmp, sizeof tmp, "%s", path);
    for (char *p = tmp + 1; *p; p++) {
        if (*p != '/') continue;
        *p = '\0';
        mkdir(tmp, 0755);
        *p = '/';
    }
    mkdir(tmp, 0755);
}

static void bind_one(const char *rootfs, const char *spec) {
    char src[PATH_MAX], dst[PATH_MAX], target[PATH_MAX];
    snprintf(src, sizeof src, "%s", spec);
    char *colon = strchr(src, ':');
    if (colon != NULL) {
        *colon = '\0';
        snprintf(dst, sizeof dst, "%s", colon + 1);
    } else {
        snprintf(dst, sizeof dst, "%s", src);
    }
    snprintf(target, sizeof target, "%s%s", rootfs, dst);
    make_dirs(target);
    if (mount(src, target, NULL, MS_BIND | MS_REC, NULL) != 0)
        fprintf(stderr, "chroot: bind %s -> %s: %s\n", src, dst, strerror(errno));
}

int main(int argc, char **argv) {
    if (argc < 5) {
        fprintf(stderr, "usage: %s <rootfs> <uid> [--bind src[:dst]]... -- <cmd...>\n", argv[0]);
        return 2;
    }
    const char *rootfs = argv[1];
    uid_t uid = (uid_t)atoi(argv[2]);

    int cmd_at = 3;
    for (; cmd_at < argc; cmd_at++) if (strcmp(argv[cmd_at], "--") == 0) break;
    if (cmd_at >= argc - 1) {
        fprintf(stderr, "chroot: missing command\n");
        return 2;
    }

    if (geteuid() != 0) {
        fprintf(stderr, "chroot: needs root\n");
        return 3;
    }

    if (unshare(CLONE_NEWNS) != 0) {
        fprintf(stderr, "chroot: unshare: %s\n", strerror(errno));
    } else {
        mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL);
    }

    for (int at = 3; at < cmd_at; at++) {
        if (strcmp(argv[at], "--bind") == 0 && at + 1 < cmd_at) bind_one(rootfs, argv[++at]);
    }

    char shm[PATH_MAX];
    snprintf(shm, sizeof shm, "%s/dev/shm", rootfs);
    make_dirs(shm);
    if (mount("tmpfs", shm, "tmpfs", 0, "size=64m,mode=1777") != 0)
        fprintf(stderr, "chroot: tmpfs /dev/shm: %s\n", strerror(errno));

    if (chroot(rootfs) != 0) {
        fprintf(stderr, "chroot: chroot: %s\n", strerror(errno));
        return 4;
    }
    if (chdir("/root") != 0) chdir("/");

    setgroups(0, NULL);
    setgid(uid);
    setuid(uid);

    execv(argv[cmd_at + 1], &argv[cmd_at + 1]);
    fprintf(stderr, "chroot: exec %s: %s\n", argv[cmd_at + 1], strerror(errno));
    return 5;
}
