# Aptoide TV 5.4.2 startup on Xbox

The three console logs show Realm aborting in its notifier thread with
`SharedGroup::BadVersion` at `librealm-jni.so+0x2462c4`. The Java transaction
error follows the abort. The desktop x64 runner built with Xbox options
reproduced the same offset when reopening the app after an initial launch.

## Changes

* Use a shared writable file view for Realm JNI mappings of `.realm.lock`
  so concurrent readers see the same transaction ring. With this change
  alone, reopening failed during file truncation.
* Implement advisory flock coordination between independent opens of the
  same regular file in one guest descriptor table. Duplicate descriptors
  share a lock. An exclusive nonblocking probe can now fail with EAGAIN.
  This does not coordinate separate host processes.
* Give nested platform fragments their own manager tied to their parent,
  including lifecycle forwarding and lookup within the parent view.
  After the Realm fix, CatalogRowsFragment reached onResume but crashed at
  line 379 because getParentFragment() always returned null.

The file lock and fragment changes are shared across platforms. The APK
and its saved app data were not patched. The desktop runner cannot verify
console-specific behavior.
