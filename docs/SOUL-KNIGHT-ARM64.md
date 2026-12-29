# Soul Knight ARM64 investigation

Soul Knight 8.7.0 runs through the ARM64 translator on an x64 host. The menu has not been verified. The local investigation branch is codex/soul-knight-arm64, based on the ARM64, Xbox graphics and audio changes in PR #140.

## Earlier evidence

Earlier PC runs got past the launch ABI mismatch and loaded the base APK, ARM64 split and Unity asset split. The game then failed before the first frame. Logs in build/soul-knight record invalid pointers learned from guest memory and accesses to blocks already released. Those runs did not establish which component managed the blocks incorrectly. Temporary heap instrumentation was removed.

## Saved registers during a translated system call

The translator saves the application's registers in a host-side context while it runs the guest Bionic syscall or fault handler. If the scheduler suspends that thread inside the handler, the garbage collector receives the active handler registers. The previous snapshot omitted the saved application registers. A Java object referenced only by one of those saved registers can be missed by the collector.

The snapshots now also populate the existing interrupted-register fields in mg_thread_regs. The Dalvik collector already scans those fields. The change covers both the worker's saved context and a live CPU snapshot. The probe includes a regression case that clears x1 inside a syscall handler, yields, and checks that both snapshot paths still expose the original x1. It also checks that the original register is restored when the handler returns.

## Verification status

The reproduction used the existing Windows x64 ARM64 probe and the Xbox-profile ARM64 core, with a 110-second time limit. The baseline exited with code 1 on an invalid read at guest PC 0x494468 before any menu was confirmed. The log is in build/soul-knight/current-branch.err. A full rebuild of the cached Dynarmic dependency stopped because its checkout referenced missing fmt source files. Building the Megler targets against the existing static dependency libraries succeeded. The Windows x64 probe passed its CPU suite, including the new parked-syscall snapshot assertions. In a follow-up run with the corrected translator and the same ARM64 core, Soul Knight still failed before the first frame. The Android main thread dereferenced an invalid pointer at guest PC 0x1c40f710 (libanort.so+0x10f710). Earlier select and reads01 runs hit the same library offset. The log is in build/soul-knight/gc-roots.err. The change fixes the snapshot defect, and this run shows it is insufficient to reach the menu. No APPX was built or deployed.
