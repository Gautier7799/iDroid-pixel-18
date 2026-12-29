// SPDX-License-Identifier: GPL-3.0-or-later
//
// mkdtemp, written here so a guest test does not depend on which level its SDK decides to
// declare it at. The iOS SDK declares mkdtemp for BSD and hides it when only POSIX is asked
// for, and a test that asks for POSIX alone then fails to build --
//
//     tests/guest/notify.c:111:9: error: call to undeclared function 'mkdtemp'
//
// Same contract as mkdtemp: six trailing X's replaced, the directory created 0700, and the name
// left in the template. It uses only calls the SDK declares at every level - mkdir, getpid,
// clock, rand - so the test builds the same way wherever it is compiled.
#ifndef IDROID_TESTS_TMPDIR_H
#define IDROID_TESTS_TMPDIR_H

#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

// 0 when the directory was made, -1 when it could not be; errno holds the reason.
static int idld_tmpdir(char *template) {
    static const char alphabet[] = "abcdefghijklmnopqrstuvwxyz0123456789";
    size_t len = strlen(template);
    size_t xs = 0;
    if (len < 7) return -1;
    while (xs < 6 && template[len - 1 - xs] == 'X') ++xs;
    if (xs != 6) return -1;
    unsigned seed = (unsigned)time(NULL) ^ (unsigned)getpid();
    for (int attempt = 0; attempt < 256; ++attempt) {
        for (size_t i = 0; i < 6; ++i) {
            seed = seed * 1103515245u + 12345u;
            template[len - 6 + i] = alphabet[(seed >> 16) % (sizeof alphabet - 1)];
        }
        if (mkdir(template, 0700) == 0) return 0;
        if (errno != EEXIST) return -1;
    }
    errno = EEXIST;
    return -1;
}

#endif
