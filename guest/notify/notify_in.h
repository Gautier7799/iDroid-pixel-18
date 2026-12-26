// SPDX-License-Identifier: GPL-3.0-or-later
//
// The notifications the app leaves for the guest: one file per notification, named for its key
// when the app has one to give it. The reader is read-only, as the SMS spool's is: it opens each
// file, parses notify-v1 and hands the record to the caller, which decides what to post.
#ifndef IDROID_NOTIFY_IN_H
#define IDROID_NOTIFY_IN_H

#include <dirent.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

#include "notify_record.h"

#define IDLD_NOTIFY_PATH 1024

// 1 when dir/name held a notify-v1 record, 0 when it did not (missing, empty, another format).
static int idld_notify_in_read(const char *dir, const char *name, idld_notify_record *out) {
    char path[IDLD_NOTIFY_PATH];
    int size = snprintf(path, sizeof(path), "%s/%s", dir, name);
    if (size <= 0 || size >= (int)sizeof(path)) return 0;
    FILE *file = fopen(path, "rb");
    if (!file) return 0;
    char text[IDLD_NOTIFY_TEXT * 2];
    size_t len = fread(text, 1, sizeof(text) - 1, file);
    fclose(file);
    text[len] = '\0';
    if (len == 0) return 0;
    return idld_notify_parse(text, len, out) == 1;
}

// 1 to stop the scan, 0 to go on.
typedef int (*idld_notify_visit)(void *context, const char *name, const idld_notify_record *record);

// Visits every regular file under dir that holds a notify-v1 record, and returns how many it
// visited, or -1 when dir cannot be opened.
static int idld_notify_in_scan(const char *dir, idld_notify_visit visit, void *context) {
    DIR *opened = opendir(dir);
    if (!opened) return -1;
    int visited = 0;
    struct dirent *entry;
    while ((entry = readdir(opened)) != NULL) {
        if (entry->d_name[0] == '.') continue;
        char path[IDLD_NOTIFY_PATH];
        int size = snprintf(path, sizeof(path), "%s/%s", dir, entry->d_name);
        if (size <= 0 || size >= (int)sizeof(path)) continue;
        struct stat info;
        if (stat(path, &info) != 0 || !S_ISREG(info.st_mode)) continue;
        idld_notify_record record;
        if (!idld_notify_in_read(dir, entry->d_name, &record)) continue;
        ++visited;
        if (visit && visit(context, entry->d_name, &record)) break;
    }
    closedir(opened);
    return visited;
}

#endif
