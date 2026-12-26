// SPDX-License-Identifier: GPL-3.0-or-later

// A message the phone received, written where Messages reads it: guest/sms/sms_store.h. The
// store here is the shape sms.db has - handle, chat, message and the joins - so what the test
// proves is what the daemon does on the phone: the message is there once, under the uuid the
// app gave it, in one chat with the address that sent it.
#define _POSIX_C_SOURCE 200809L

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../../guest/sms/sms_in.h"
#include "../../guest/sms/sms_store.h"
#include "tmpdir.h"

static int failures;

static void check(int ok, const char *what) {
    if (!ok) {
        fprintf(stderr, "smsstore test failed: %s\n", what);
        ++failures;
    }
}

static long long count(sqlite3 *db, const char *sql) {
    sqlite3_stmt *stmt = NULL;
    if (sqlite3_prepare_v2(db, sql, -1, &stmt, NULL) != SQLITE_OK) return -1;
    long long value = -1;
    if (sqlite3_step(stmt) == SQLITE_ROW) value = sqlite3_column_int64(stmt, 0);
    sqlite3_finalize(stmt);
    return value;
}

static idld_sms_record received(const char *uuid, const char *address, const char *body,
                                long long ms) {
    idld_sms_record r;
    idld_sms_defaults(&r);
    snprintf(r.uuid, sizeof(r.uuid), "%s", uuid);
    snprintf(r.address, sizeof(r.address), "%s", address);
    snprintf(r.body, sizeof(r.body), "%s", body);
    r.timestamp = ms;
    return r;
}

// The chain the daemon runs: what the app left under sms-in/, read, then written. The visit
// is the whole of the consumer - a message the phone received, in the store, once.
typedef struct {
    sqlite3 *db;
    int written;
    int refused;
} consumer;

static int consume(void *context, const char *name, const idld_sms_record *record) {
    consumer *c = context;
    int written = idld_sms_store_insert(c->db, record);
    if (written < 0) {
        fprintf(stderr, "smsstore test failed: %s refused by the store\n", name);
        ++c->refused;
    } else {
        c->written += written;
    }
    return 0;
}

static int write_file(const char *dir, const char *name, const char *text) {
    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *file = fopen(path, "wb");
    if (!file) return 0;
    fwrite(text, 1, strlen(text), file);
    fclose(file);
    return 1;
}

int main(void) {
    sqlite3 *db = NULL;
    if (sqlite3_open(":memory:", &db) != SQLITE_OK) {
        fprintf(stderr, "smsstore test failed: no store\n");
        return 1;
    }
    const char *schema =
        "CREATE TABLE handle(ROWID INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT, service TEXT,"
        " country TEXT);"
        "CREATE TABLE chat(ROWID INTEGER PRIMARY KEY AUTOINCREMENT, guid TEXT, chat_identifier TEXT,"
        " service_name TEXT, display_name TEXT);"
        "CREATE TABLE message(ROWID INTEGER PRIMARY KEY AUTOINCREMENT, guid TEXT, text TEXT,"
        " handle_id INTEGER, service TEXT, account TEXT, date INTEGER, date_read INTEGER,"
        " is_from_me INTEGER, is_sent INTEGER, is_delivered INTEGER, cache_has_attachments INTEGER);"
        "CREATE TABLE chat_message_join(chat_id INTEGER, message_id INTEGER, message_date INTEGER);"
        "CREATE TABLE chat_handle_join(chat_id INTEGER, handle_id INTEGER);";
    check(idld_sms_store_run(db, schema), "the store's tables are made");

    // 2026-12-24T12:00:00Z, so the store's date is the epoch's seconds since 2001 in nanoseconds.
    long long ms = 1798113600000LL;
    idld_sms_record first = received("in-11", "+962790000000", "one", ms);
    check(idld_sms_store_insert(db, &first) == 1, "the first message is written");
    check(count(db, "SELECT COUNT(*) FROM message") == 1, "one message in the store");
    check(count(db, "SELECT COUNT(*) FROM handle WHERE id = '+962790000000' AND service = 'SMS'") == 1,
          "one handle for the address");
    check(count(db, "SELECT COUNT(*) FROM chat WHERE chat_identifier = '+962790000000'") == 1,
          "one chat with the address");
    check(count(db, "SELECT COUNT(*) FROM chat_message_join") == 1, "the message is in the chat");
    check(count(db, "SELECT COUNT(*) FROM chat_handle_join") == 1, "the address is in the chat");
    check(count(db, "SELECT is_from_me FROM message") == 0, "the message is not ours");
    check(count(db, "SELECT text FROM message") == 0 ||
              count(db, "SELECT CASE WHEN text = 'one' THEN 0 ELSE 1 END FROM message") == 0,
          "the body is the one the phone received");
    check(count(db, "SELECT date FROM message") ==
              (ms / 1000 - IDLD_SMS_EPOCH_SECONDS) * IDLD_SMS_NANOS,
          "the date is the store's");

    // The same record again - a scan that runs twice, or a spool file left behind: not twice.
    check(idld_sms_store_insert(db, &first) == 0, "the second write is the record already there");
    check(count(db, "SELECT COUNT(*) FROM message") == 1, "still one message");

    // Another message from the same address joins the same chat and handle.
    idld_sms_record second = received("in-12", "+962790000000", "two", ms + 1000);
    check(idld_sms_store_insert(db, &second) == 1, "the second message is written");
    check(count(db, "SELECT COUNT(*) FROM message") == 2, "two messages in the store");
    check(count(db, "SELECT COUNT(*) FROM handle") == 1, "one handle for both");
    check(count(db, "SELECT COUNT(*) FROM chat") == 1, "one chat for both");
    check(count(db, "SELECT COUNT(*) FROM chat_message_join") == 2, "both messages are in the chat");
    check(count(db, "SELECT COUNT(*) FROM chat_handle_join") == 1, "the address is in the chat once");

    // A message from another address is another chat.
    idld_sms_record third = received("in-13", "+962791111111", "three", ms + 2000);
    check(idld_sms_store_insert(db, &third) == 1, "the third message is written");
    check(count(db, "SELECT COUNT(*) FROM chat") == 2, "two chats");
    check(count(db, "SELECT COUNT(*) FROM handle") == 2, "two handles");

    // What the app writes, as the app writes it: the reader reads the directory, the store
    // writes what it found.
    char dir[] = "/tmp/idroid-smsstore-XXXXXX";
    if (idld_tmpdir(dir) != 0) {
        fprintf(stderr, "smsstore test failed: no temporary directory\n");
        ++failures;
    } else {
        check(write_file(dir, "in-20", "v1\ndir=in\nid=20\naddr=+962792222222\nbody=five\n"
                                      "ts=1798113603000\nstate=received\nuuid=in-20\n"),
              "a message the phone received is left for the guest");
        check(write_file(dir, "in-21", "v1\ndir=in\nid=21\naddr=+962792222222\nbody=six\n"
                                      "ts=1798113604000\nstate=received\n"),
              "another, named by its file");
        consumer c = {db, 0, 0};
        check(idld_sms_in_scan(dir, consume, &c) == 2, "the reader finds both");
        check(c.refused == 0 && c.written == 2, "the consumer writes both");
        check(count(db, "SELECT COUNT(*) FROM message WHERE guid = 'in-20'") == 1,
              "the first is in the store under its uuid");
        check(count(db, "SELECT COUNT(*) FROM message WHERE guid = 'in-21'") == 1,
              "the second is in the store under its file's name");
        check(count(db, "SELECT COUNT(*) FROM message WHERE text = 'six'") == 1,
              "its body is the one the file held");
        check(count(db, "SELECT COUNT(*) FROM chat WHERE chat_identifier = '+962792222222'") == 1,
              "both are in one chat with the address");

        // The same directory again, as a second pass over a spool that was not emptied.
        consumer again = {db, 0, 0};
        check(idld_sms_in_scan(dir, consume, &again) == 2, "the reader finds both again");
        check(again.written == 0 && again.refused == 0, "and writes neither again");
        check(count(db, "SELECT COUNT(*) FROM message WHERE guid LIKE 'in-2%'") == 2,
              "the store holds each message once");
    }

    // A record the store cannot place is refused, and nothing of it is written.
    idld_sms_record nameless = received("", "+962790000000", "four", ms);
    check(idld_sms_store_insert(db, &nameless) == -1, "a record with no uuid is refused");
    idld_sms_record placeless = received("in-14", "", "five", ms);
    check(idld_sms_store_insert(db, &placeless) == -1, "a record with no address is refused");
    check(count(db, "SELECT COUNT(*) FROM message") == 5, "the refused records are not in the store");

    sqlite3_close(db);
    if (failures == 0) puts("smsstore test ok");
    return failures != 0;
}
