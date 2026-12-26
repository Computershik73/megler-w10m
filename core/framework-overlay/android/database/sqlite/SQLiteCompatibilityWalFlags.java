/*
 * Copyright (C) 2017 The Android Open Source Project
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
 * Whether a database that asks for no journal of its own has a write-ahead log all the same, as Android 9 had it and later
 * ones have only where a global setting says so. Here the flag sqlite-compat-wal does: an app's own copy of a database's
 * file, made while the database is open, would miss what is in the log.
 *
 * @hide
 */
public class SQLiteCompatibilityWalFlags {
    private SQLiteCompatibilityWalFlags() {
    }

    /** @hide */
    public static boolean isLegacyCompatibilityWalEnabled() {
        return megler.Native.flag("sqlite-compat-wal");
    }

    /** @hide */
    public static String getWALSyncMode() {
        return SQLiteGlobal.getWALSyncMode();
    }

    /** @hide */
    public static long getTruncateSize() {
        return -1;
    }

    /** @hide */
    public static void reset() {
    }
}
