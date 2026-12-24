// SPDX-License-Identifier: GPL-3.0-or-later
//
// What the guest does with a message the phone received: it goes into the store Messages reads,
// /var/mobile/Library/SMS/sms.db, as an SMS from the address that sent it. The app leaves one
// record per message under sms-in/ (guest/sms/sms_in.h); this writes it where the chat list
// finds it, once, under the record's uuid as the message's guid.
//
// The tables and columns are the ones the store has: handle, chat, message, and the joins
// between them. Nothing is created here - a store without them is not this store, and the
// insert answers -1 rather than making its own.
#ifndef IDROID_SMS_STORE_H
#define IDROID_SMS_STORE_H

#include <sqlite3.h>
#include <stdio.h>
#include <string.h>
#include <time.h>

#include "sms_record.h"

// The store counts time from 2001-01-01 in nanoseconds; a record counts epoch milliseconds.
#define IDLD_SMS_EPOCH_SECONDS 978307200LL
#define IDLD_SMS_NANOS 1000000000LL

static long long idld_sms_store_date(long long epoch_ms) {
    if (epoch_ms <= 0) return 0;
    return (epoch_ms / 1000LL - IDLD_SMS_EPOCH_SECONDS) * IDLD_SMS_NANOS;
}

// 1 when the store answered the statement with a row (its first column is a ROWID), 0 when it
// answered none, -1 when it could not be asked.
static int idld_sms_store_query(sqlite3 *db, const char *sql, const char *a, const char *b,
                                long long *out) {
    sqlite3_stmt *stmt = NULL;
    if (sqlite3_prepare_v2(db, sql, -1, &stmt, NULL) != SQLITE_OK) return -1;
    if (a) sqlite3_bind_text(stmt, 1, a, -1, SQLITE_TRANSIENT);
    if (b) sqlite3_bind_text(stmt, 2, b, -1, SQLITE_TRANSIENT);
    int step = sqlite3_step(stmt);
    int found = 0;
    if (step == SQLITE_ROW) {
        *out = sqlite3_column_int64(stmt, 0);
        found = 1;
    } else if (step != SQLITE_DONE) {
        found = -1;
    }
    sqlite3_finalize(stmt);
    return found;
}

// 1 when the statement ran, 0 when it did not.
static int idld_sms_store_run(sqlite3 *db, const char *sql) {
    char *why = NULL;
    int rc = sqlite3_exec(db, sql, NULL, NULL, &why);
    if (why) sqlite3_free(why);
    return rc == SQLITE_OK;
}

// The ROWID of the handle for address, made when the store has none.
static long long idld_sms_store_handle(sqlite3 *db, const char *address) {
    long long rowid = 0;
    int found = idld_sms_store_query(db, "SELECT ROWID FROM handle WHERE id = ?1 AND service = 'SMS'",
                                     address, NULL, &rowid);
    if (found == 1) return rowid;
    if (found < 0) return -1;

    sqlite3_stmt *stmt = NULL;
    if (sqlite3_prepare_v2(db, "INSERT INTO handle(id, service, country) VALUES(?1, 'SMS', '')", -1,
                           &stmt, NULL) != SQLITE_OK) return -1;
    sqlite3_bind_text(stmt, 1, address, -1, SQLITE_TRANSIENT);
    int ok = sqlite3_step(stmt) == SQLITE_DONE;
    sqlite3_finalize(stmt);
    if (!ok) return -1;
    return sqlite3_last_insert_rowid(db);
}

// The ROWID of the one chat with address, made when the store has none.
static long long idld_sms_store_chat(sqlite3 *db, const char *address) {
    long long rowid = 0;
    int found = idld_sms_store_query(db,
        "SELECT ROWID FROM chat WHERE chat_identifier = ?1 AND service_name = 'SMS'",
        address, NULL, &rowid);
    if (found == 1) return rowid;
    if (found < 0) return -1;

    sqlite3_stmt *stmt = NULL;
    if (sqlite3_prepare_v2(db,
            "INSERT INTO chat(guid, chat_identifier, service_name, display_name) "
            "VALUES(?1, ?1, 'SMS', '')", -1, &stmt, NULL) != SQLITE_OK) return -1;
    sqlite3_bind_text(stmt, 1, address, -1, SQLITE_TRANSIENT);
    int ok = sqlite3_step(stmt) == SQLITE_DONE;
    sqlite3_finalize(stmt);
    if (!ok) return -1;
    return sqlite3_last_insert_rowid(db);
}

// 1 when the record is now in the store, 0 when it was there already (its uuid is the guid),
// -1 when the store refused it.
static int idld_sms_store_insert(sqlite3 *db, const idld_sms_record *record) {
    if (!db || !record || record->uuid[0] == '\0' || record->address[0] == '\0') return -1;

    long long seen = 0;
    int known = idld_sms_store_query(db, "SELECT ROWID FROM message WHERE guid = ?1",
                                     record->uuid, NULL, &seen);
    if (known == 1) return 0;
    if (known < 0) return -1;

    long long handle = idld_sms_store_handle(db, record->address);
    if (handle < 0) return -1;
    long long chat = idld_sms_store_chat(db, record->address);
    if (chat < 0) return -1;

    long long date = idld_sms_store_date(record->timestamp);
    if (!idld_sms_store_run(db, "BEGIN IMMEDIATE")) return -1;

    sqlite3_stmt *stmt = NULL;
    int rc = sqlite3_prepare_v2(db,
        "INSERT INTO message(guid, text, handle_id, service, account, date, date_read,"
        " is_from_me, is_sent, is_delivered, cache_has_attachments)"
        " VALUES(?1, ?2, ?3, 'SMS', 'SMS', ?4, 0, 0, 1, 1, 0)", -1, &stmt, NULL);
    if (rc != SQLITE_OK) {
        idld_sms_store_run(db, "ROLLBACK");
        return -1;
    }
    sqlite3_bind_text(stmt, 1, record->uuid, -1, SQLITE_TRANSIENT);
    sqlite3_bind_text(stmt, 2, record->body, -1, SQLITE_TRANSIENT);
    sqlite3_bind_int64(stmt, 3, handle);
    sqlite3_bind_int64(stmt, 4, date);
    int ok = sqlite3_step(stmt) == SQLITE_DONE;
    sqlite3_finalize(stmt);
    if (!ok) {
        idld_sms_store_run(db, "ROLLBACK");
        return -1;
    }
    long long message = sqlite3_last_insert_rowid(db);

    char join[512];
    snprintf(join, sizeof(join),
             "INSERT INTO chat_message_join(chat_id, message_id, message_date) VALUES(%lld, %lld, %lld);"
             "INSERT INTO chat_handle_join(chat_id, handle_id) SELECT %lld, %lld"
             " WHERE NOT EXISTS (SELECT 1 FROM chat_handle_join WHERE chat_id = %lld AND handle_id = %lld);",
             chat, message, date, chat, handle, chat, handle);
    if (!idld_sms_store_run(db, join) || !idld_sms_store_run(db, "COMMIT")) {
        idld_sms_store_run(db, "ROLLBACK");
        return -1;
    }
    return 1;
}

#endif
