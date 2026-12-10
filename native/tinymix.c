#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>
#include <fcntl.h>
#include <unistd.h>
#include <dirent.h>
#include <sys/ioctl.h>
#include <sound/asound.h>

static int open_control_device(void) {
    char path[128];
    for (int i = 0; i < 8; i++) {
        snprintf(path, sizeof(path), "/dev/snd/controlC%d", i);
        int fd = open(path, O_RDWR);
        if (fd >= 0) return fd;
    }
    DIR *d = opendir("/dev/snd");
    if (d) {
        struct dirent *e;
        while ((e = readdir(d)) != NULL) {
            if (strncmp(e->d_name, "controlC", 8) == 0) {
                snprintf(path, sizeof(path), "/dev/snd/%s", e->d_name);
                int fd = open(path, O_RDWR);
                if (fd >= 0) { closedir(d); return fd; }
            }
        }
        closedir(d);
    }
    return -1;
}

static void to_lower(char *s) {
    for (; *s; s++) *s = (char)tolower((unsigned char)*s);
}

static int name_matches(const char *a, const char *b) {
    char x[128], y[128];
    snprintf(x, sizeof(x), "%s", a);
    snprintf(y, sizeof(y), "%s", b);
    to_lower(x); to_lower(y);
    return strcmp(x, y) == 0;
}

static void print_value(int fd, struct snd_ctl_elem_info *info) {
    struct snd_ctl_elem_value val;
    memset(&val, 0, sizeof(val));
    val.id = info->id;
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_READ, &val) < 0) {
        printf("?\n");
        return;
    }
    switch (info->type) {
        case SNDRV_CTL_ELEM_TYPE_BOOLEAN:
            printf("%s", val.value.integer.value[0] ? "On" : "Off");
            break;
        case SNDRV_CTL_ELEM_TYPE_INTEGER:
            printf("%ld", val.value.integer.value[0]);
            break;
        case SNDRV_CTL_ELEM_TYPE_ENUMERATED: {
            int idx = val.value.enumerated.item[0];
            struct snd_ctl_elem_info tmp = *info;
            tmp.value.enumerated.item = (unsigned int)idx;
            if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_INFO, &tmp) >= 0)
                printf("%s", tmp.value.enumerated.name);
            else
                printf("%d", idx);
            break;
        }
        default:
            printf("-");
            break;
    }
}

static int do_list(int fd) {
    struct snd_ctl_elem_list list;
    memset(&list, 0, sizeof(list));
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) {
        printf("FAIL: ioctl list\n");
        return 1;
    }
    int total = (int)list.count;
    struct snd_ctl_elem_id *ids = calloc(total > 0 ? total : 1, sizeof(struct snd_ctl_elem_id));
    if (!ids) return 1;
    memset(&list, 0, sizeof(list));
    list.offset = 0;
    list.space = (unsigned int)total;
    list.pids = ids;
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) {
        printf("FAIL: ioctl list2\n");
        free(ids);
        return 1;
    }
    int used = (int)list.used;
    if (used <= 0) used = total;
    for (int i = 0; i < used; i++) {
        struct snd_ctl_elem_info info;
        memset(&info, 0, sizeof(info));
        info.id = ids[i];
        if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_INFO, &info) < 0) continue;
        printf("%d  ", i);
        switch (info.type) {
            case SNDRV_CTL_ELEM_TYPE_BOOLEAN: printf("BOOL  "); break;
            case SNDRV_CTL_ELEM_TYPE_INTEGER: printf("INT   "); break;
            case SNDRV_CTL_ELEM_TYPE_ENUMERATED: printf("ENUM  "); break;
            case SNDRV_CTL_ELEM_TYPE_BYTES: printf("BYTES "); break;
            default: printf("OTHER "); break;
        }
        printf("%u  \"%s\"  ", info.count, info.id.name);
        print_value(fd, &info);
        printf("\n");
    }
    free(ids);
    return 0;
}

static int find_control(int fd, const char *name, struct snd_ctl_elem_id *out_id, struct snd_ctl_elem_info *out_info) {
    struct snd_ctl_elem_list list;
    memset(&list, 0, sizeof(list));
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) return -1;
    int total = (int)list.count;
    struct snd_ctl_elem_id *ids = calloc(total > 0 ? total : 1, sizeof(struct snd_ctl_elem_id));
    if (!ids) return -1;
    memset(&list, 0, sizeof(list));
    list.offset = 0;
    list.space = (unsigned int)total;
    list.pids = ids;
    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_LIST, &list) < 0) { free(ids); return -1; }
    int used = (int)list.used;
    if (used <= 0) used = total;
    for (int i = 0; i < used; i++) {
        struct snd_ctl_elem_info info;
        memset(&info, 0, sizeof(info));
        info.id = ids[i];
        if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_INFO, &info) < 0) continue;
        if (name_matches((const char *)info.id.name, name)) {
            *out_id = ids[i];
            *out_info = info;
            free(ids);
            return 0;
        }
    }
    free(ids);
    return -1;
}

static int truthy(const char *v) {
    char b[64];
    snprintf(b, sizeof(b), "%s", v);
    to_lower(b);
    if (!strcmp(b, "1") || !strcmp(b, "on") || !strcmp(b, "enabled") || !strcmp(b, "true") || !strcmp(b, "yes")) return 1;
    if (!strcmp(b, "0") || !strcmp(b, "off") || !strcmp(b, "disabled") || !strcmp(b, "false") || !strcmp(b, "no")) return 0;
    return atoi(v);
}

static int do_set(int fd, const char *name, const char *value) {
    struct snd_ctl_elem_id id;
    struct snd_ctl_elem_info info;
    memset(&id, 0, sizeof(id));
    memset(&info, 0, sizeof(info));
    if (find_control(fd, name, &id, &info) != 0) {
        printf( "FAIL: control not found: %s\n", name);
        return 1;
    }

    struct snd_ctl_elem_value val;
    memset(&val, 0, sizeof(val));
    val.id = id;

    int numeric = 1;
    for (const char *p = value; *p; p++) {
        if (!isdigit((unsigned char)*p)) { numeric = 0; break; }
    }

    if (info.type == SNDRV_CTL_ELEM_TYPE_ENUMERATED) {
        if (numeric) {
            int idx = atoi(value);
            if (idx < 0 || (unsigned int)idx >= info.value.enumerated.items) {
                printf( "FAIL: enum index out of range\n");
                return 1;
            }
            val.value.enumerated.item[0] = (unsigned char)idx;
        } else {
            int found = -1;
            for (unsigned int j = 0; j < info.value.enumerated.items; j++) {
                struct snd_ctl_elem_info tmp = info;
                tmp.value.enumerated.item = j;
                if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_INFO, &tmp) < 0) continue;
                if (name_matches((const char *)tmp.value.enumerated.name, value)) {
                    found = (int)j;
                    break;
                }
            }
            if (found < 0) {
                printf( "FAIL: enum value not found: %s\n", value);
                return 1;
            }
            val.value.enumerated.item[0] = (unsigned char)found;
        }
    } else if (info.type == SNDRV_CTL_ELEM_TYPE_BOOLEAN) {
        val.value.integer.value[0] = truthy(value);
    } else if (info.type == SNDRV_CTL_ELEM_TYPE_INTEGER) {
        val.value.integer.value[0] = atol(value);
    } else {
        printf( "FAIL: unsupported control type\n");
        return 1;
    }

    if (ioctl(fd, SNDRV_CTL_IOCTL_ELEM_WRITE, &val) < 0) {
        printf("FAIL: ioctl write\n");
        return 1;
    }
    return 0;
}

int main(int argc, char **argv) {
    int fd = open_control_device();
    if (fd < 0) {
        printf( "FAIL: cannot open control device\n");
        return 1;
    }

    if (argc <= 1) {
        return do_list(fd);
    }
    if (argc == 2) {
        // allow "tinymix name" to print? just list
        return do_list(fd);
    }
    const char *name = argv[1];
    const char *value = argv[2];
    int rc = do_set(fd, name, value);
    close(fd);
    if (rc == 0) printf("OK\n");
    return rc;
}
