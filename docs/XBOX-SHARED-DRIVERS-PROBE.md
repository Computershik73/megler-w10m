# Xbox publisher folder graphics DLL probe

Use the main Megler package with both ANGLE and Mesa included. The probe is off
by default. No driver DLL needs to be uploaded.

1. Start the updated package once to create LocalState\flags, then terminate it.
2. In Xbox Device Portal, open File Explorer and select that package. Upload
   tools/shared-drivers-probe.txt into LocalState\flags.
3. Cold-start Megler. The flag is consumed before the first load attempt. Wait
   for the final report line and close Megler before playing.
4. Download LocalState\shared-drivers-probe.txt. The same entries appear in
   LocalState\megler.log with the prefix "shared-drivers:". If startup stops,
   keep the partial report and the log. Upload the flag again to repeat.

The probe creates a unique directory in the publisher cache returned by
GetPublisherCacheFolder("shared"). It copies only the five known packaged
DLLs there, checks each copy against its packaged source and holds a read
handle while loading it. LocalState contains the flag and report only.
It requests absolute paths with LoadLibraryExW and checks the actual path
with GetModuleFileNameW. The normal package and system dependency search
remains in effect. Mesa's Gallium driver is loaded before its GLES and EGL
libraries. Each family is unloaded in reverse order and its test files removed
where possible. A crash may leave the directory named in the report.

- PASS requires matching module paths and the glGetString and eglGetDisplay
  exports on the respective front ends. Check both family summaries.
- INCONCLUSIVE means the module was already present or came from another path.
- FAIL identifies the stage and decimal Win32 error. A copy failure is not a
  loader result. Error 126 at load time can also indicate a missing dependency.

This tests native image loading from the publisher directory in the requesting
package. It does not test a second package reusing the same files, create a
graphics context, render frames or remove dependencies from per-app packages.
The translator and normal graphics selection remain unchanged.

## Xbox result on build 0.1.0.991

Windows.Xbox 10.0.26100.9691 x64 loaded all five modules from the publisher's
shared directory on Q: in the main Megler package. Both ANGLE and Mesa passed
the path checks and the front-end export checks for glGetString and eglGetDisplay.
The probe ran from 17:42:00.198 to 17:42:00.348. The core reported ready at
17:42:00.419. The next check is to render from a separate app package without
local copies of those five DLLs, testing each backend independently.

## Shared runtime for separate Xbox apps

The main Xbox x64 package keeps its original DLLs. When it makes or updates an
individual app, Megler publishes each needed DLL to
`shared\drivers\x64\<sha256>\<filename>` under the publisher. A verified
temporary copy is renamed into place. An existing matching copy is reused.
Package creation fails if the requested set cannot be published and verified.
Older hashes are retained because installed and pending packages can still
refer to them.

The signed individual package carries `XboxDrivers-v1.txt` instead of the
driver binaries. Its contents are concatenated lowercase SHA-256 digests, 64
characters each, with no separators, in this order.

1. libGLESv2.dll
2. libEGL.dll
3. libgallium_wgl.dll (Mesa only)
4. libGLESv2_mesa.dll (Mesa only)
5. libEGL_mesa.dll (Mesa only)

ANGLE-only packages use 128 bytes. Mesa packages use 320 bytes and retain
ANGLE for fallback. Mesa support DLLs and licenses remain in Mesa packages.
The previous layout contained 5,505,536 and 22,110,720 bytes respectively
for the two sets before compression. The first app using each DLL also
requires one copy in the publisher folder.

The x64 core and ARM64 translation host use the same loader. The loader
checks each digest with the file held open against writing and deletion,
loads dependencies first, checks module locations and front-end exports,
and keeps the handles for the process. The publisher directory is never added
to the DLL search path. The main app and legacy packages use packaged DLLs.

### Console verification pending

- Update existing individual apps from Megler's Library to opt them in.
  Changing an ANGLE-only app to Mesa requires updating its package again.
- Inspect a new app package for the hash record and absence of all five DLLs.
  Launch two separate apps with matching drivers. Check their logs for
  `shared-drivers: loaded` paths pointing to the same hashes.
- Verify actual frames on both backends and with the ARM64 translator.
  If files go missing or fail verification, update that app from Megler to
  republish them. Close and reopen the app to use the repaired files.

The earlier 991 probe demonstrated loading in the main package only.
Cross-package rendering still needs verification on the Xbox.
