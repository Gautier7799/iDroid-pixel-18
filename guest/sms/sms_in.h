// SPDX-License-Identifier: GPL-3.0-or-later
//
// The records the app leaves under sms-in/: one file per message the phone received, named
// for its uuid ("in-<id>"). The reader is read-only: it opens each file, parses sms-v1 and
// hands the record to the caller, which decides what to do with it.
#ifndef IDROID_SMS_IN_H
#define IDROID_SMS_IN_H

#include <dirent.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>

#include "sms_record.h"

#define IDLD_SMS_PATH 1024

// 1 when dir/name held an sms-v1 record, 0 when it did not (missing, empty, another format).
// A record without a uuid field takes the file's name, which is the uuid the app gave it.
static int idld_sms_in_read(const char *dir, const char *name, idld_sms_record *out) {
    char path[IDLD_SMS_PATH];
    int size = snprintf(path, sizeof(path), "%s/%s", dir, name);
    if (size <= 0 || size >= (int)sizeof(path)) return 0;
    FILE *file = fopen(path, "rb");
    if (!file) return 0;
    char text[IDLD_SMS_BODY * 2];
    size_t len = fread(text, 1, sizeof(text) - 1, file);
    fclose(file);
    text[len] = '\0';
    if (len == 0) return 0;
    if (idld_sms_parse(text, len, out) != 1) return 0;
    if (out->uuid[0] == '\0') idld_copy(out->uuid, sizeof(out->uuid), name);
    return 1;
}

// 1 to stop the scan, 0 to go on.
typedef int (*idld_sms_visit)(void *context, const char *name, const idld_sms_record *record);

// Visits every regular file under dir that holds an sms-v1 record, and returns how many it
// visited, or -1 when dir cannot be opened. Files come in the order the directory gives them:
// a caller that needs the messages' order sorts them by timestamp, as the store does.
static int idld_sms_in_scan(const char *dir, idld_sms_visit visit, void *context) {
    DIR *open = opendir(dir);
    if (!open) return -1;
    int count = 0;
    struct dirent *entry;
    while ((entry = readdir(open)) != NULL) {
        if (entry->d_name[0] == '.') continue;
        char path[IDLD_SMS_PATH];
        int size = snprintf(path, sizeof(path), "%s/%s", dir, entry->d_name);
        if (size <= 0 || size >= (int)sizeof(path)) continue;
        struct stat st;
        if (stat(path, &st) != 0 || !S_ISREG(st.st_mode)) continue;
        idld_sms_record record;
        if (!idld_sms_in_read(dir, entry->d_name, &record)) continue;
        ++count;
        if (visit && visit(context, entry->d_name, &record)) break;
    }
    closedir(open);
    return count;
}

#endif
