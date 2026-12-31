/*
 * megler-helper: puts the apps Megler makes of APKs in /Applications and takes them away (app/ios/MGSeparateApps.m).
 *
 *   megler-helper install NAME...   /var/mobile/Library/Megler/separate/NAME.app -> /Applications/NAME.app
 *   megler-helper remove NAME...    /Applications/NAME.app taken away
 *   megler-helper update FILE       a newer Megler installed (dpkg -i): FILE only Megler_<version>_iOS.deb in
 *                                   /var/mobile/Library/Megler/ota, and only Megler's own package (app/ios/MGOta.h)
 *
 *   megler-helper open URL          in a second, a megler:// or megler-NAME:// URL opened, as mobile, for a Megler that
 *                                   ends and starts again (app/ios/MGSystem.m, MGOpenAfterEnd)
 *
 * then (not after open) uicache, as mobile, so that SpringBoard shows what changed. Megler runs as mobile, and /Applications is root's:
 * the package installs this program setuid root (postinst). So it does as little as it can as root and trusts nothing it
 * is given: a NAME is "Megler-" and letters, digits, dots, hyphens and underscores; an app is made only of the regular
 * files of its staging folder (an Info.plist, icons), copied, and of the one executable there is, a symbolic link this
 * program makes itself to Megler's own (/Applications/Megler.app/Megler). Nothing else in /Applications is touched.
 */
#include <CoreFoundation/CoreFoundation.h>
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

#define STAGING "/var/mobile/Library/Megler/separate"
#define APPS "/Applications"
#define MEGLER "/Applications/Megler.app/Megler"
#define MOBILE 501
/* Megler's own updates, downloaded and checked there by Megler (app/ios/MGOta.h). */
#define OTA "/var/mobile/Library/Megler/ota/"
#define PACKAGE "ru.computershik.megler"

static int name_ok(const char *name)
{
    const char *p;
    if (strncmp(name, "Megler-", 7) || strlen(name) < 8 || strlen(name) > 200) return 0;
    for (p = name + 7; *p; p++)
        if (!((*p >= 'a' && *p <= 'z') || (*p >= 'A' && *p <= 'Z') || (*p >= '0' && *p <= '9') || *p == '.' || *p == '-' || *p == '_'))
            return 0;
    return strcmp(name + 7, ".") && strcmp(name + 7, "..");
}

/* A folder and everything in it, without following a link out of it. */
static int remove_tree(const char *path)
{
    struct stat st;
    DIR *d;
    struct dirent *e;
    char sub[1024];
    if (lstat(path, &st) != 0) return errno == ENOENT ? 0 : -1;
    if (!S_ISDIR(st.st_mode)) return unlink(path);
    if (!(d = opendir(path))) return -1;
    while ((e = readdir(d))) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        snprintf(sub, sizeof(sub), "%s/%s", path, e->d_name);
        remove_tree(sub);
    }
    closedir(d);
    return rmdir(path);
}

static int copy_file(const char *from, const char *to)
{
    char buf[65536];
    ssize_t n;
    int in = open(from, O_RDONLY | O_NOFOLLOW), out, ok = 1;
    if (in < 0) return -1;
    out = open(to, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0644);
    if (out < 0) {
        close(in);
        return -1;
    }
    while ((n = read(in, buf, sizeof(buf))) > 0)
        if (write(out, buf, (size_t)n) != n) ok = 0;
    if (n < 0) ok = 0;
    close(in);
    close(out);
    return ok ? 0 : -1;
}

static int install(const char *name)
{
    char from[512], to[512], file_from[1024], file_to[1024];
    DIR *d;
    struct dirent *e;
    struct stat st;
    int files = 0;
    snprintf(from, sizeof(from), STAGING "/%s.app", name);
    snprintf(to, sizeof(to), APPS "/%s.app", name);
    if (lstat(from, &st) != 0 || !S_ISDIR(st.st_mode) || st.st_uid != MOBILE) {
        fprintf(stderr, "megler-helper: no staged %s\n", from);
        return -1;
    }
    remove_tree(to);
    if (mkdir(to, 0755) != 0) {
        fprintf(stderr, "megler-helper: %s: %s\n", to, strerror(errno));
        return -1;
    }
    if (!(d = opendir(from))) return -1;
    while ((e = readdir(d))) {
        if (e->d_name[0] == '.' || strchr(e->d_name, '/') || !strcmp(e->d_name, "Megler")) continue;
        snprintf(file_from, sizeof(file_from), "%s/%s", from, e->d_name);
        snprintf(file_to, sizeof(file_to), "%s/%s", to, e->d_name);
        if (lstat(file_from, &st) != 0 || !S_ISREG(st.st_mode)) continue;
        if (copy_file(file_from, file_to) == 0) files++;
    }
    closedir(d);
    snprintf(file_to, sizeof(file_to), "%s/Megler", to);
    if (symlink(MEGLER, file_to) != 0 || files == 0) {
        fprintf(stderr, "megler-helper: %s could not be made\n", to);
        remove_tree(to);
        return -1;
    }
    remove_tree(from);
    printf("installed %s\n", name);
    return 0;
}

static int uninstall(const char *name)
{
    char to[512];
    snprintf(to, sizeof(to), APPS "/%s.app", name);
    if (remove_tree(to) != 0) {
        fprintf(stderr, "megler-helper: %s: %s\n", to, strerror(errno));
        return -1;
    }
    printf("removed %s\n", name);
    return 0;
}

/* A program run as root and waited for, its standard output in `out` (NULL: as it is); its exit status, or -1. */
static int run(const char *const argv[], char *out, size_t size)
{
    int fds[2] = { -1, -1 }, status = -1;
    pid_t pid;
    if (out && pipe(fds) != 0) return -1;
    pid = fork();
    if (pid == 0) {
        if (out) {
            dup2(fds[1], 1);
            close(fds[0]);
            close(fds[1]);
        }
        execv(argv[0], (char *const *)argv);
        _exit(127);
    }
    if (out) {
        size_t n = 0;
        ssize_t r;
        close(fds[1]);
        while (pid > 0 && n + 1 < size && (r = read(fds[0], out + n, size - 1 - n)) > 0) n += (size_t)r;
        out[n] = 0;
        close(fds[0]);
    }
    if (pid < 0 || waitpid(pid, &status, 0) < 0) return -1;
    return WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

/*
 * A newer Megler installed over this one (dpkg -i): only a file Megler downloaded into its folder of updates and checked
 * against GitHub's SHA-256 (app/ios/MGOta.m), named as a release names Megler for iOS (Megler_<version>_iOS.deb), and only
 * Megler's own package -- dpkg-deb asked its name first -- so that the helper installs nothing else as root.
 */
static int update(const char *path)
{
    const char *name = strrchr(path, '/');
    char package[256];
    struct stat st;
    const char *const ask[] = { "/usr/bin/dpkg-deb", "-f", path, "Package", NULL };
    const char *const install[] = { "/usr/bin/dpkg", "-i", path, NULL };
    size_t n;
    name = name ? name + 1 : path;
    if (strncmp(path, OTA, strlen(OTA)) || strchr(path + strlen(OTA), '/') || strstr(path, "..") || strncmp(name, "Megler_", 7) ||
        (n = strlen(name)) < 16 || strcmp(name + n - 8, "_iOS.deb") || lstat(path, &st) != 0 || !S_ISREG(st.st_mode)) {
        fprintf(stderr, "megler-helper: not an update of Megler's: %s\n", path);
        return -1;
    }
    if (run(ask, package, sizeof(package)) != 0 || strcmp(strtok(package, "\r\n") ?: "", PACKAGE)) {
        fprintf(stderr, "megler-helper: %s is not Megler's package\n", name);
        return -1;
    }
    if (run(install, NULL, 0) != 0) {
        fprintf(stderr, "megler-helper: dpkg did not install %s\n", name);
        return -1;
    }
    printf("installed %s\n", name);
    return 0;
}

/* uicache as the user mobile, as it is meant to run, waited for. */
static void refresh(void)
{
    pid_t pid = fork();
    int status;
    if (pid == 0) {
        setgid(MOBILE);
        setuid(MOBILE);
        execl("/usr/bin/uicache", "uicache", (char *)NULL);
        _exit(127);
    }
    if (pid > 0) waitpid(pid, &status, 0);
}

/*
 * A URL of Megler's opened through SpringBoard (its private SBSOpenSensitiveURLAndUnlock, which asks for an entitlement,
 * tools/ios-helper.entitlements). Cydia's uiopen did it on iOS 6 and opens nothing on iOS 7.
 */
static int open_url(const char *text)
{
    void *sbs;
    void (*open)(CFURLRef url, char flags);
    CFStringRef s;
    CFURLRef url;
    const char *p;
    if (strncmp(text, "megler:", 7) && strncmp(text, "megler-", 7)) return -1;
    for (p = text; *p; p++) if ((unsigned char)*p <= ' ' || (unsigned char)*p > '~') return -1;
    if (setgid(MOBILE) != 0 || setuid(MOBILE) != 0) return -1;
    sleep(1);
    sbs = dlopen("/System/Library/PrivateFrameworks/SpringBoardServices.framework/SpringBoardServices", RTLD_LAZY);
    open = sbs ? (void (*)(CFURLRef, char))dlsym(sbs, "SBSOpenSensitiveURLAndUnlock") : NULL;
    s = CFStringCreateWithCString(NULL, text, kCFStringEncodingUTF8);
    url = s ? CFURLCreateWithString(NULL, s, NULL) : NULL;
    if (!url) return -1;
    if (open) {
        open(url, 1);
        return 0;
    }
    execl("/usr/bin/uiopen", "uiopen", text, (char *)NULL);
    return -1;
}

int main(int argc, char **argv)
{
    int i, failed = 0, install_mode;
    if (argc < 3 || (strcmp(argv[1], "install") && strcmp(argv[1], "remove") && strcmp(argv[1], "update") && strcmp(argv[1], "open"))) {
        fprintf(stderr, "usage: megler-helper install|remove Megler-NAME... | update Megler_VERSION_iOS.deb | open URL\n");
        return 2;
    }
    if (!strcmp(argv[1], "open")) return argc != 3 || open_url(argv[2]) != 0;
    if (setuid(0) != 0 || setgid(0) != 0) {
        fprintf(stderr, "megler-helper: not setuid root (the package's postinst makes it so)\n");
        return 1;
    }
    umask(022);
    if (!strcmp(argv[1], "update")) {
        failed = argc != 3 || update(argv[2]) != 0;
        refresh();
        return failed ? 1 : 0;
    }
    install_mode = !strcmp(argv[1], "install");
    for (i = 2; i < argc; i++) {
        if (!name_ok(argv[i])) {
            fprintf(stderr, "megler-helper: not an app of Megler's: %s\n", argv[i]);
            failed++;
            continue;
        }
        if ((install_mode ? install(argv[i]) : uninstall(argv[i])) != 0) failed++;
    }
    refresh();
    return failed ? 1 : 0;
}
