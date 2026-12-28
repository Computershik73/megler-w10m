# ARM64 host import coverage

## Unity graphics initialization

### Bounty of One 1.0.244 function pointer audit

The ARM64 library extracted from the supplied APK matched the local analysis
copy byte for byte. The static scan matched 268 distinct GLES names stored in
228 slots. It followed ADRP/ADD string references, a resolver call and a store
of x0 through x19, optionally after a null check, in the range 0x710000 to
0x750000. Other instruction sequences may exist. A store or a call site does
not establish that a particular driver takes that branch.

| Unity slot | Operation | Bridge behavior |
| --- | --- | --- |
| 0x78 | 3D framebuffer attachment | Translate the explicit 3D target to a layer on ES 3 when needed |
| 0x1a8 | Multisample texture allocation | Prefer the original entry, otherwise use immutable ES storage for initial allocation |
| 0x228 | Discard attachments | Validate the guest attachment list |
| 0x330, 0x598 | Multisample rendering | Check both texture and renderbuffer entry points |
| 0x3a0 | Image copy | Read the seven arguments beyond x7 from the guest stack |
| 0x3f0, 0x400 | Base vertex draws | Account for signed base vertex and primitive restart in client array bounds |
| 0x5f0, 0x710 | Buffer unmap and timer result | Reuse compatible translated entry points where available |

The call sites at 0x73f310 and 0x73f9ec branch through slots 0x78 and
0x1a8 respectively. ES immutable storage cannot redefine an existing texture
or add multisampling to an unsupported context. Driver validation still applies.

265 names have source-level adapters or conditional aliases. Availability
depends on the driver. The two callback spellings at 0x390 require guest
callback dispatch and the direct-state texture query at 0x3b0 requires
desktop GL support. The bridge filters KHR_debug and EXT_direct_state_access
instead of exposing these incomplete interfaces. Android frame timestamp
and presentation time extensions are also filtered without their functions.

The graphics probe now checks selected advertised extensions through guest
symbol lookup. This audit did not compile the DLL or run the probe or the game.

### Null label setter in Bounty of One 1.0.244

The 17:01 Xbox session reached a null PC with LR 0x11fac590.
Subtracting the logged libunity.so base 0x11860000 gives return offset
0x74c590. The preceding call enters 0x73d574 and tail-branches through
one of two slots. The APK resolves glObjectLabel or glObjectLabelKHR
into slot 0x348 and glLabelObjectEXT into slot 0x368. Only the getters
were bound before this change. The log does not distinguish the slots.

The bridge now binds all three setters when the driver exports them,
handles EXT markers and filters debug extensions with missing entry points
from both extension enumeration paths. KHR_debug remains hidden without
guest callback support. This diagnosis is based on static analysis.
The updated DLL still needs a build and a console run.

### Earlier state query failure

Bounty of One reported an unsupported GLES query for 34076 (GL_MAX_CUBE_MAP_TEXTURE_SIZE).
The ARM64 bridge now forwards this scalar query, the renderbuffer size limit,
subpixel precision and the cube map binding to the active GLES driver.
The graphics probe checks scalar output bounds for these limits and shader component limits.
The reported error came from the console message. The older session log ends
at mg_thread_set_interrupt. Console startup after this change remains unverified.

### GLES state coverage

The follow-up source audit compared the bridge with the local ANGLE
`GetQueryParameterInfo` implementation and GLES headers. It found 216 missing
fixed-size state names, including 214 scalar results, a two-value multisample
line width range and the eight-value primitive bounding box. All 324 fixed-size
GLES 2/3 names identified in that ANGLE checkout now match the driver's output
widths. Format lists still use their runtime counts. The driver decides whether
each query is valid for the active context. Unknown widths still fail explicitly.

The bridge also forwards object label queries and EXT timer query results when
the driver exports them. Bounty of One's ARM64 Unity library contains strings
for `glGetQueryObjectui64vNV` and `glGetTextureParameteriv`. Neither appears
in Megler's GLES adapters or the local ANGLE GLES headers. A string reference
does not prove execution. No build or runtime test was performed for this audit.

The staged Xbox ARM64 core requested 444 distinct names. The earlier scan found 339.
Of the 105 additional names, 55 now have guest implementations, data slots or bridges
to existing code. The other 50 have explicit unsupported results, diagnostics or
no-op hooks. This is source coverage for this ELF. It does not establish runtime
compatibility or confirm that Bounty of One starts.

## Implemented paths

- The C library bridge handles floating-point registers and integer output pointers,
  32-bit wide characters, assertion reporting, time conversion, guest environment
  variables and unbuffered streams. Standard streams are ELF data slots.
- File operations reuse the guest mount restrictions and handle table. Private file
  views copy the data eagerly. Shared writable views use Windows app mappings.
- Anonymous sections retain shared backing across aliases, handle closure and
  virtual fork. Private section views are eager copies. File sections snapshot
  their source. The loader still prefers private code copies.
- Guest workers expose names, notes, wait state, saved registers, callbacks and
  CPU time sampled at scheduling boundaries. Cycle counts use CPU nanoseconds.
  Event waits yield to the scheduler. The native fork API returns -1 with a reason.
  Virtual fork continues through MEGLER_PROCESS_FORK.
- The bridge links the existing APPX manifest and PRI sources plus zlib CRC32.
  It translates guest pointers and copies owned output back to guest memory.
  Identity selection follows the compile definitions of the linked manifest source.

## Limits

Native process handles, foreign handles, cross-instance file locking, native
module loading, hardware probes, native debugging and some profiling features
remain unavailable. Replacing a reservation with a section in one operation
returns zero and leaves the reservation intact. The guest inherits files and
sections through its process snapshot. Per-handle inheritance toggles are ignored.
Optional host hooks for socket notification, stderr watching, host reserves and
the available-memory probe have no native counterpart in this bridge.

## Verification

Run the source audit from the repository root with
`python tools/arm64-translation/unbound.py build/appx-xbox-x64/stage/megler-core-arm64.so`.
The runtime target runs it when CMake finds Python, llvm-nm and either
MEGLER_ARM64_CORE or the staged Xbox core at configuration time. The scanner
recognizes binding patterns and can miss conditional runtime differences.

The source audit reported zero missing names. A negative fixture confirmed that
comments, log strings and probe-only bindings do not satisfy the check.
The C++ probe now checks standard stream relocation, native fork refusal and
shared data across virtual fork. No build, C++ probe or console run was performed.
