# Xbox graphics changes and regression testing

## Incident and scope

The investigation started after reports of video glitches that persisted beyond app exit and sometimes preceded an Xbox reboot. The 0.1.0.885 logs show Play Store presenting frames. A later YouTube session shows an H.264 decoder closing during suspension, followed by an unresponsive UI thread. The available captures do not include the original YouTube-to-Play-Store handoff or a console reboot record. In these logs, the 0x887A000B value in the refresh field comes from the frame statistics query.

The changes are in Megler's integration layer. The ANGLE and Mesa source trees and binaries were unchanged.

## Changes

| Area | Change |
|---|---|
| TextureView shared textures | A copy without a keyed mutex must have a D3D11 completion query. A missing query, timeout or failed query makes the compositor reject the candidate rather than publish an incomplete frame. The caller can read the pixels back through CPU memory. [GfxHost.cpp](../app/Megler/player/GfxHost.cpp) |
| Shared texture ring | On Xbox, failure to confirm the previous copy invalidates the layer resources and rejects the frame. Previously the compositor counted the late copy and continued. [GfxHost.cpp](../app/Megler/player/GfxHost.cpp) |
| Device loss | The window reports the D3D11 device that actually failed. Recovery ignores reports from replaced devices, and the window stops issuing frame completion queries after marking its device lost. [WindowHost.cpp](../app/Megler/player/WindowHost.cpp), [GfxHost.cpp](../app/Megler/player/GfxHost.cpp) |
| Window suspension | The window trims its own device only if presentation is paused, the device is valid and the presentation lock is available. A busy render thread cannot make the UI wait for that lock during suspension. [WindowHost.cpp](../app/Megler/player/WindowHost.cpp) |
| Compositor suspension | The compositor coordinates its device trim with recovery and skips it while recovery is replacing the device. Separate log messages mark file settlement and graphics trimming. [Session.cpp](../app/Megler/player/Session.cpp), [GfxHost.cpp](../app/Megler/player/GfxHost.cpp), [App.cpp](../app/Megler/App.cpp) |
| DXVA readback | A decoder frame from a device that reports removal is dropped before copying. Staging texture creation and mapping failures reach the device recovery path with the original device. The pixel copy checks row pitch and releases every successful mapping. [CodecHost.cpp](../app/Megler/player/CodecHost.cpp) |
| EGL readback | Java and native readback paths return EGL_CONTEXT_LOST after detecting an ANGLE device loss or Mesa D3D12 reset. They check the device before restoring graphics state or publishing the pixels. [mg_java_gl.c](../core/src/drivers/mg_java_gl.c), [mg_egl.c](../core/src/ndk/mg_egl.c) |

## Verification scope

The changed C++ units passed compilation checks with Xbox definitions, and the changed EGL C units passed x64 and ARM64 compilation checks. The ANGLE device-loss test includes assertions for both entry to and exit from EGL readback. [mg_gl_tests.c](../core/tests/mg_gl_tests.c)

The Windows harness can exercise the Xbox-specific branches with the EGL stand-in and with the local ANGLE binaries. The Windows harness does not reproduce the Xbox system compositor, its GPU driver or a real app switch. For the console procedure, see [Xbox graphics fault reproduction](XBOX.md#graphics-faults-when-switching-apps).

## Regression results on Windows

The test executable used the Xbox graphics branches with `MG_TEST_XBOX_GRAPHICS=1`. The machine reported AMD Radeon Graphics for the compositor. These runs used the workspace's existing x64 ANGLE binaries. Logs are in `build/tests-win-xbox` and can be opened locally using the paths below.

| Test | Checks | Failures | Coverage |
|---|---:|---:|---|
| [EGL with the stand-in provider](../build/tests-win-xbox/video-regression-final-egl.log) | 587 | 0 | EGL rendering and readback, ANGLE device-removal assertions and simulated Mesa device loss |
| [Window](../build/tests-win-xbox/video-regression-final-window.log) | 35 | 0 | Swap chain and device recovery on the PC without a XAML panel |
| [Direct2D compositor](../build/tests-win-xbox/video-regression-final-gfx.log) | 1,659 | 0 | GPU rendering, simulated device loss, recovery and software fallback |
| [Media Foundation and DXVA](../build/tests-win-xbox/video-regression-final-codec.log) | 173 | 0 | Software decoding, hardware H.264 output and readback, and decoding after simulated device loss |
| [ANGLE at the PC's feature level](../build/tests-win-xbox/video-regression-final-angle.log) | 256 | 0 | OpenGL ES rendering, shared pbuffers and surface composition with the local ANGLE DLLs |
| [Missing Mesa DLLs](../build/tests-win-xbox/video-regression-final-mesa-missing.log) | 261 | 0 | Fallback to ANGLE and rendering after fallback |
| [ANGLE with 9_3 requested](../build/tests-win-xbox/video-regression-final-angle-9_3.log) | 185 | 2 | The actual D3D feature level was 11_0. The 9_3 renderer and RGB565 pbuffer checks failed. |

The [9_3 baseline](../build/tests-win-xbox/video-regression-baseline-angle-9_3.log) reproduced both failures with the same DLLs, machine and build profile. For this comparison, the ANGLE tests, EGL implementation, Java GL bridge and compositor were rebuilt from `c24e94e8` and linked with the same remaining test objects. The run used a separate scratch directory and did not compare saved images across feature levels.

The [initial missing-Mesa test](../build/tests-win-xbox/video-regression-angle-mesa-missing.log) and the [baseline test](../build/tests-win-xbox/video-regression-baseline-mesa-missing.log) both reached ANGLE but failed because the test's log capture only recognized older wording. The test now accepts both messages and still checks the fallback reason and the active backend. The production fallback code was unchanged. [mg_angle_windows.c](../core/tests/mg_angle_windows.c)

The runs found no new failure in the covered paths. They do not establish behavior on an Xbox during a real app switch or after a driver reset. Real Mesa D3D12 rendering on the console, the system compositor, and the reported persistent glitches and reboots still need hardware verification.
