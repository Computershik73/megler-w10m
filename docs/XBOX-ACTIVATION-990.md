# Xbox activation failure in local build 990

Both Visual Studio and Dev Home failed to open the main Megler app. Visual Studio reported `0xD007139F` for `Microsoft.MicrosoftEdge.Megler_8wekyb3d8bbwe!App`. The cause remains open.

## Evidence and limits

- The supplied boot markers at 17:35:06.343 and 17:35:06.599 match the UI log starting at 17:35:06.652 for **989**. That session reached suspension. It says nothing about where 990 stopped.
- The local Xbox x64 CopyToDevice recipe names version 0.1.0.990 and the same app ID as the error. All 515 package paths were unique. Each source matched its layout copy byte for byte. The layout manifest SHA-256 matched the recipe. This does not verify files or registration on the console.
- The merge at `0bc2c4ba` incorporated 301 commits from CMP through `30dbf05f` (1014) relative to `55ba1e47`. The tracked pre-merge working tree snapshot was `8d7c32ac`. Local package versions and upstream release numbers differ.
- No exact 989 executable was available. The binary comparison below uses the December 24 executable and map in `build/settings-fix` as a proxy. The new executable and map are from `build/appx-xbox-x64`.

## Startup comparison

1. **Loader and C++ startup.** The PE import comparison found 265 earlier entries and 266 now. The only addition was a normal import of `TryAcquireSRWLockShared` from `api-ms-win-core-synch-l1-1-0.dll`. Commit `ddfbdb8d` introduced its use in `core/src/host/mg_host_win32.c`. A missing entry point could stop startup before logging. There is no evidence yet that this Xbox lacks it. The compared subsystem, OS version, stack and heap settings were unchanged.
2. **Static initialization.** Seven additional named initializers belong to ordinary C++ strings, containers and a shared future in CameraHost, WifiHost, PhoneState and NotificationHost. Disassembly of the two notification initializers shows allocation and destructor registration. Neither starts Windows notification services.
3. **Entry and XAML.** The entry sequence in `app/Megler/App.cpp` is unchanged. It records `wWinMain reached`, initializes the MTA, calls Application::Start and records `XAML started` before creating App. The marker writer in `shell/ShellLog.cpp` can return without writing. Resuming a live process also skips the entry point.
4. **Core and UI.** New toast and background activation handling has separate triggers. Early phone, notification and permission preparation runs after core initialization for individual Android app packages. AppShell changed visibility, orientation and timer handling. AppPackage defers a service APK check by 20 seconds. These changes cannot explain a confirmed failure before the entry point.
5. **Packaging.** The Windows manifest source did not change. The Desktop translator default preserves Xbox discovery. The translator, ANGLE and Mesa are absent from the executable's direct imports. The shared-driver probe was added after this executable was linked.

## UWP support and alternatives

Microsoft lists [TryAcquireSRWLockShared](https://learn.microsoft.com/en-us/windows/win32/api/synchapi/nf-synchapi-tryacquiresrwlockshared) among the [APIs implemented by all UWP devices](https://learn.microsoft.com/en-us/uwp/win32-and-com/win32-apis). The table places it in the exact imported contract from Windows 10 build 16299 onward. The package minimum is 19041. The Series S reported 26100.9691 in the previous log. The earlier executable already used the same contract for other SRW operations. This makes a missing import unlikely. This is a platform contract check, not a runtime probe on the console.

The two uses in `core/src/host/mg_host_win32.c` need different treatment if the API ever has to be removed.

- In `places_take(false)`, the host already waits on contention. It could call AcquireSRWLockShared directly and time the whole acquisition, including uncontended overhead. Keep the priority handling and matching release. The x64 core loader reaches this path via mg_mem_reserve in `mg_core_loader.c` during initializeCore, after the UI log starts.
- In `places_await()`, the host makes at most 105 attempts because the collector may have suspended a thread holding the lock. An unconditional blocking call could deadlock. One conservative alternative is TryAcquireSRWLockExclusive with ReleaseSRWLockExclusive, only for this brief probe, keeping the retry limit. It also fails when other readers are present and would increase contention. Keep the current shared probe unless an actual loader failure is demonstrated. See [SRW lock modes](https://learn.microsoft.com/en-us/windows/win32/sync/slim-reader-writer--srw--locks).

## Additional checks and a reversible diagnostic

- The link, stage and layout copies of Megler.exe have identical SHA-256 hashes. The static TLS data grew from 116 to 164 bytes with no extra zero fill.
- Compared the undefined dynamic symbols of the packaged x64 megler-core.so to both actual import tables in the packaged Megler.exe using its linker map. All 467 names had non-null entries, including mg_path_add_root, mg_path_changes and mg_mem_places_waited. This checks name resolution locally. It cannot verify ABI behavior or what was transferred to the Xbox.
- Commit `458df8e5` changed megler_init to keep directory handles for LocalState and shared storage before mg_core_init. The Windows host skips registration if native functions are unavailable or opening the directory fails. Only if a new log reaches core loading and then stalls during initialization, try an empty `LocalState\flags\whole-paths` file and start a fresh process. Compare the last startup lines and remove the file after the comparison. This skips root registration, leaving the flag cache and the loader unchanged. It cannot affect OS activation or early XAML startup.
- The previous log records file activation. A Dev Home launch uses OnLaunched and can also take the diagnostics path through picturesDiag::start. This path predates the merge. Compare like launch types when testing.

## Next capture

Record the installed version, running process and time on the Xbox before launching. Preserve any crash dump. Close a remaining Megler instance and launch once from Dev Home. Compare LocalState markers with the attempt time. If neither updates, collect activation and loader events plus the Visual Studio deployment output. Look for an actual module or entry-point error before changing synchronization code. If only the first marker appears, inspect apartment and XAML startup. If both appear, inspect the fresh UI log and exception stack. Preserve app data and the matching executable and PDB.
