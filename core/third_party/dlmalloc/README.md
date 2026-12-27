# dlmalloc 2.8.6

Doug Lea's malloc, public domain (CC0; `NOTICE`), as Android 9 has it in `external/dlmalloc`: `malloc.c` unchanged.

Only Megler for iOS uses it: `core/src/host/darwin/mg_darwin_malloc.c` includes it, says why, and gives it its settings
and where its memory comes from. Nothing else compiles this folder.
