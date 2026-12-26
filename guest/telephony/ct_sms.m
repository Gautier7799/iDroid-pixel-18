// SPDX-License-Identifier: GPL-3.0-or-later

// Text messages on the guest's side of the bridge (idroid-telephonyd, IDTL_DOMAIN_SMS).
//
// What this file does, and what it does not:
//
//   * It keeps the spool. A request the guest sends is written whole into
//     Library/iDroidSms/sms-out/ and renamed into place; a message the phone received is
//     acknowledged only after iOS has taken it. The host keeps its file until that
//     acknowledgement arrives, so a frame lost to a disconnect loses no message.
//   * It does NOT invent a way into iOS. Delivery needs the selectors of CoreTelephony's message
//     centre, and this tree holds no iOS binary to read them from. A guess at a private
//     interface is a guess that silently drops messages, so until a device run gives the real
//     names (idroid_ct_sms_probe prints them) delivery answers "no ios path": the host keeps the
//     message, and the reason is in the log and in the acknowledgement.
#import <Foundation/Foundation.h>
#import <objc/message.h>
#import <objc/runtime.h>

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sqlite3.h>
#include <sys/stat.h>
#include <unistd.h>

#include "../sms/sms_store.h"

#include "../sms/sms_wire.h"
#include "protocol.h"

// The spool the app writes to as well: the app's GuestPaths.SMS is this path under its root.
#define IDROID_SMS_ROOT_DEFAULT "/private/var/mobile/Library/iDroidSms"
#define IDROID_SMS_PATH_MAX 1024

static const char *sms_root(void) {
  const char *env = getenv("IDROID_SMS_ROOT");
  return env != NULL && env[0] != '\0' ? env : IDROID_SMS_ROOT_DEFAULT;
}

static int sms_path(char *out, size_t cap, const char *dir, const char *name) {
  int n = snprintf(out, cap, "%s/%s/%s", sms_root(), dir, name);
  return n > 0 && (size_t)n < cap;
}

static void sms_mkdirs(void) {
  char path[IDROID_SMS_PATH_MAX];
  snprintf(path, sizeof(path), "%s", sms_root());
  mkdir(path, 0755);
  for (const char *dir = "sms-in"; dir != NULL;
       dir = strcmp(dir, "sms-in") == 0 ? "sms-out" : strcmp(dir, "sms-out") == 0 ? "sms-sent" : NULL) {
    snprintf(path, sizeof(path), "%s/%s", sms_root(), dir);
    mkdir(path, 0755);
  }
}

// Written whole and renamed into place, as the app writes its own: a reader never sees half a
// message, and a crash leaves a .tmp file that is not a record.
static int sms_write(const char *dir, const char *name, const char *text, size_t len) {
  if (!idld_sms_valid_name(name)) return 0;
  char final[IDROID_SMS_PATH_MAX];
  char temp[IDROID_SMS_PATH_MAX];
  char directory[IDROID_SMS_PATH_MAX];
  if (!sms_path(final, sizeof(final), dir, name)) return 0;
  snprintf(directory, sizeof(directory), "%s/%s", sms_root(), dir);
  snprintf(temp, sizeof(temp), "%s/.%s.tmp", directory, name);
  FILE *file = fopen(temp, "wb");
  if (file == NULL) {
    NSLog(@"idroid-telephonyd: cannot write %s (%s)", temp, strerror(errno));
    return 0;
  }
  size_t wrote = fwrite(text, 1, len, file);
  fclose(file);
  if (wrote != len || rename(temp, final) != 0) {
    unlink(temp);
    return 0;
  }
  return 1;
}

static int sms_remove(const char *dir, const char *name) {
  if (!idld_sms_valid_name(name)) return 0;
  char path[IDROID_SMS_PATH_MAX];
  if (!sms_path(path, sizeof(path), dir, name)) return 0;
  return unlink(path) == 0;
}

// One record, sent as a frame of the SMS domain.
static void sms_send_record(uint16_t type, const idld_sms_record *record) {
  char text[IDLD_SMS_BODY * 4 + 512];
  size_t len = idld_sms_encode(record, text, sizeof(text));
  if (len == 0) return;
  idroid_telephony_send_frame(type, 0, text, (uint32_t)len);
}

static void sms_ack(const char *uuid, const char *state) {
  idld_sms_record record;
  idld_sms_defaults(&record);
  idld_copy(record.direction, sizeof(record.direction), "in");
  idld_copy(record.uuid, sizeof(record.uuid), uuid != NULL ? uuid : "");
  idld_copy(record.state, sizeof(record.state), state);
  sms_send_record(IDTL_MSG_SMS_ACK, &record);
}

// --- the way into iOS -------------------------------------------------------
//
// The message centre is where an incoming text has to arrive for iOS to file it in Messages: the
// same object imagent and Messages read the store through. Its selectors are not in this tree and
// are not guessed at here; idroid_ct_sms_probe prints them from a running guest.

static id sms_message_centre(void) {
  Class centre = objc_getClass("CTMessageCenter");
  if (centre == Nil) return nil;
  SEL shared = sel_registerName("sharedMessageCenter");
  if (![centre respondsToSelector:shared]) return nil;
  return ((id (*)(id, SEL))objc_msgSend)(centre, shared);
}

#define IDROID_SMS_STORE_PATH "/var/mobile/Library/SMS/sms.db"

// The store Messages reads, written directly: the one way into iOS that needs no selector of a
// private interface, because the file and its tables are the interface. 1 when the message is
// in it (written now, or written by an earlier pass under the same uuid), 0 with the reason in
// `why` when it is not.
static int sms_store_deliver(const idld_sms_record *record, char *why, size_t cap) {
  sqlite3 *db = NULL;
  if (sqlite3_open_v2(IDROID_SMS_STORE_PATH, &db, SQLITE_OPEN_READWRITE, NULL) != SQLITE_OK) {
    snprintf(why, cap, "no sms store: %s", db ? sqlite3_errmsg(db) : "cannot open");
    if (db) sqlite3_close(db);
    return 0;
  }
  int written = idld_sms_store_insert(db, record);
  if (written < 0) snprintf(why, cap, "sms store refused: %s", sqlite3_errmsg(db));
  sqlite3_close(db);
  return written >= 0;
}

// 1 when iOS took the message; 0 with the reason in `why` when it did not.
static int sms_deliver(const idld_sms_record *record, char *why, size_t cap) {
  if (sms_store_deliver(record, why, cap)) return 1;

  // The store is not writable: the message centre is the other way in, and no selector of it is
  // known from this tree. Naming one would be a guess at a private interface, and a wrong guess
  // drops the message, so the host keeps it and the store's reason is the one reported.
  id centre = sms_message_centre();
  if (centre == nil) {
    char store_why[IDLD_SMS_REASON];
    snprintf(store_why, sizeof(store_why), "%s", why);
    snprintf(why, cap, "%s; no ct message centre", store_why);
    return 0;
  }
  return 0;
}

void idroid_ct_sms_probe(void) {
  @autoreleasepool {
    Class centre = objc_getClass("CTMessageCenter");
    printf("CTMessageCenter: %s\n", centre == Nil ? "absent" : "present");
    if (centre != Nil) {
      unsigned int count = 0;
      Method *methods = class_copyMethodList(object_getClass((id)centre), &count);
      printf("class methods:\n");
      for (unsigned int i = 0; i < count; ++i)
        printf("  + %s\n", sel_getName(method_getName(methods[i])));
      free(methods);
      methods = class_copyMethodList(centre, &count);
      printf("instance methods:\n");
      for (unsigned int i = 0; i < count; ++i)
        printf("  - %s\n", sel_getName(method_getName(methods[i])));
      free(methods);
    }
    // Every class whose name says it carries a text message, so the next step has names to
    // choose from instead of guesses.
    int total = objc_getClassList(NULL, 0);
    if (total > 0) {
      // calloc hands back void *: under ARC a cast to the class list it fills is the way to
      // say so, and the memory stays ours to free.
      Class *classes = (__unsafe_unretained Class *)calloc((size_t)total, sizeof(Class));
      if (classes != NULL) {
        total = objc_getClassList(classes, total);
        printf("classes with SMS or Message in the name:\n");
        for (int i = 0; i < total; ++i) {
          const char *name = class_getName(classes[i]);
          if (strstr(name, "SMS") != NULL || strstr(name, "Message") != NULL)
            printf("  %s\n", name);
        }
        free(classes);
      }
    }
    fflush(stdout);
  }
}

// --- the domain -------------------------------------------------------------

void idroid_ct_sms_init(void) {
  sms_mkdirs();
  NSLog(@"idroid-telephonyd: sms spool at %s", sms_root());
}

void idroid_ct_sms_handle_frame(uint16_t type, uint16_t flags, const uint8_t *payload,
                                uint32_t length) {
  (void)flags;
  if (payload == NULL || length == 0) return;
  idld_sms_record record;
  if (idld_sms_parse((const char *)payload, length, &record) != 1) {
    NSLog(@"idroid-telephonyd: sms frame type=0x%04x is not a record", type);
    return;
  }
  if (!idld_sms_valid_name(record.uuid)) {
    NSLog(@"idroid-telephonyd: sms frame type=0x%04x has no usable name", type);
    return;
  }
  switch (type) {
    case IDTL_MSG_SMS_SEND: {
      // The guest asked for this one: the file is the request the app's poll sends, and the
      // answer comes back by the same name. A resend of the same name is the same request.
      char text[IDLD_SMS_BODY * 4 + 512];
      size_t len = idld_sms_encode(&record, text, sizeof(text));
      if (len == 0 || !sms_write("sms-out", record.uuid, text, len)) {
        sms_ack(record.uuid, "rejected: cannot queue");
        return;
      }
      sms_ack(record.uuid, "queued");
      return;
    }
    case IDTL_MSG_SMS_INCOMING: {
      // Nothing is acknowledged until iOS has the message: the host keeps its file until then.
      char why[IDLD_SMS_REASON] = "no ios path";
      if (sms_deliver(&record, why, sizeof(why))) {
        sms_ack(record.uuid, "handed");
        return;
      }
      char state[IDLD_SMS_STATE];
      snprintf(state, sizeof(state), "rejected: %s", why);
      sms_ack(record.uuid, state);
      return;
    }
    case IDTL_MSG_SMS_ACK:
      // The host queued a request of ours: the spool copy has done its work.
      if (strcmp(record.state, "queued") == 0) sms_remove("sms-out", record.uuid);
      return;
    case IDTL_MSG_SMS_RESULT:
      // One part's answer for a request of ours: the app keeps the record in sms-sent/.
      return;
    case IDTL_MSG_SMS_SYNC:
    case IDTL_MSG_SMS_SYNC_RESULT:
      // The host replays its spool when the link comes up, and one message is one frame.
      return;
    default:
      NSLog(@"idroid-telephonyd: unknown sms frame type=0x%04x", type);
      return;
  }
}
