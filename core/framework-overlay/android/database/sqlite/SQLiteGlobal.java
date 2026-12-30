/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package android.database.sqlite;

/**
 * What every database connection has in common: Android's own values (its config.xml, android-14.0.0_r29), which are
 * resources and system properties there.
 *
 * @hide
 */
public final class SQLiteGlobal {
    /** @hide */
    public static final String SYNC_MODE_FULL = "FULL";

    /** @hide */
    static final String WIPE_CHECK_FILE_SUFFIX = "-wipecheck";

    /** @hide */
    public static volatile String sDefaultSyncMode;

    private static native int nativeReleaseMemory();

    /** Whether a journal is cut at the end of a transaction, and not removed (sqlite/mg_sqlite.c, "Journals that stay"). */
    private static native boolean nativeJournalsStay();

    private SQLiteGlobal() {
    }

    /** Attempts to release memory by pruning the SQLite page cache: the number of bytes that were freed. */
    public static int releaseMemory() {
        return nativeReleaseMemory();
    }

    /** The page size a new database gets (db: /data's block size). */
    public static int getDefaultPageSize() {
        return 4096;
    }

    /**
     * The journal mode when WAL is not in use (db_default_journal_mode): TRUNCATE, as on Android, where making and removing files
     * is what costs (BlackBerry 10). On Windows waiting for the disk does: with the journal deleted a write waits for it three
     * times, with it cut to nothing four.
     */
    public static String getDefaultJournalMode() {
        return nativeJournalsStay() ? SQLiteDatabase.JOURNAL_MODE_TRUNCATE : SQLiteDatabase.JOURNAL_MODE_DELETE;
    }

    /** The journal's size limit in bytes (db_journal_size_limit). */
    public static int getJournalSizeLimit() {
        return 524288;
    }

    /** The synchronization mode when WAL is not in use (db_default_sync_mode). */
    public static String getDefaultSyncMode() {
        final String mode = sDefaultSyncMode;
        return mode != null ? mode : SQLiteDatabase.SYNC_MODE_FULL;
    }

    /** The synchronization mode when in WAL mode (db_wal_sync_mode): nothing waits for the disk at a commit. */
    public static String getWALSyncMode() {
        final String mode = sDefaultSyncMode;
        return mode != null ? mode : SQLiteDatabase.SYNC_MODE_NORMAL;
    }

    /** After how many pages the write-ahead log is written into the database (db_wal_autocheckpoint). */
    public static int getWALAutoCheckpoint() {
        return 100;
    }

    /** The connection pool's size when in WAL mode (db_connection_pool_size). */
    public static int getWALConnectionPoolSize() {
        return 4;
    }

    /** How long a connection may be idle, in ms, where idle ones are closed (db_default_idle_connection_timeout). */
    public static int getIdleConnectionTimeout() {
        return 30000;
    }

    /** A write-ahead log larger than this is cut as its database is opened (db_wal_truncate_size). */
    public static long getWALTruncateSize() {
        return 1048576;
    }

    /** @hide */
    public static boolean checkDbWipe() {
        return false;
    }
}
