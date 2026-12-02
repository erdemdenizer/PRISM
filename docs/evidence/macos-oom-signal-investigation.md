# The OOM Guard memory signal on macOS: what was measured, and why it is not enough

- Date: 2026-11-29
- System: macOS 26.6.2 (build 25G83), Apple M2, 8 logical processors, 16 GiB, page size 16384 bytes,
  locale tr_TR, on AC power. Repository at `main` `9e3fcfe`, Temurin 25.0.5+8.
- Decision: **B — nothing in the product changes. macOS stays `UNVALIDATED`, and OOM Guard there
  monitors, warns and logs** (ADR-0015 §7).

## Why the question was open

ADR-0015 §7 fails closed: a system is validated only when two things are documented and checked,
the system's available-memory signal and the per-process resident memory. macOS was not validated
because OSHI reads `free + inactive` pages from `host_statistics64(HOST_VM_INFO64)`, a sum Apple
does not define as available memory, and because in CI the reading fell by only 0.23 to 0.28 of the
memory a process took, where Windows and Linux fall by about 1.0.

Two things had to be told apart: whether the *reading* is wrong, and whether the *demo* is unusual.
The demo writes one distinct 8-byte stamp per 4 KiB and leaves the rest of each page zero, and the
macOS memory compressor can hold such pages in very little physical memory.

## What was measured

### 1. The signal as the product reads it, with the product's demo

`OomSignalValidationTest`, three runs on this Mac (W1; the lines are verbatim in
[macos-validation-2026-11-29.md](macos-validation-2026-11-29.md)): the reading fell by **0.75, 0.72 and
0.44** of M and recovered by **0.84, 0.77 and 0.52**, with M = 512 MiB. Better than the 0.23 to 0.28 of CI,
and the third run is below the half of M that Windows and Linux are held to. `vm_stat` and
`memory_pressure` were recorded before and after each run and a sampler wrote `kern.memorystatus_level`,
the page counts and the swap in use once a second throughout (`logs/mem/oom-signal-run{1,2,3}.tsv`). No
swap was in use at any point and the system never left its normal state, so nothing here was measured
under pressure.

`OomResidentValidationTest`, once:

```
oom-resident: os=Mac OS X idle=48MiB M=256MiB first=312MiB second=312MiB gone=true
```

312 MiB listed for 256 MiB held, in two listings, and the record gone after the exit. That is the same
shape as Linux's 311 MiB and Windows' 309 MiB. **The per-process resident memory on macOS is reliable**,
and ADR-0015 §7's second requirement is met: `proc_pidinfo(PROC_PIDTASKINFO)`'s `pti_resident_size`, which
OSHI reads, is documented and behaves.

### 2. Incompressible memory: the compressor is **not** the explanation

ADR-0015 §7 supposes that the demo's pages, which hold one 8-byte stamp per 4 KiB and are otherwise zero,
are so compressible that the macOS compressor keeps them out of physical memory, and that this is why the
signal falls short. A measurement tool was written for this trip (`results/w4-incompressible/`, deliberately
not committed: the decision below changes nothing in the product, so there is nothing for it to guard). It
repeats the validation's measurement with a choice of what the held pages contain — the demo's stamped and
otherwise zero pages, or every byte from a `SplittableRandom` of a fixed seed, which the compressor cannot
squeeze — and it reads the available memory through OSHI, exactly as PRISM does.

Five runs, M = 512 MiB, on a quiet machine:

```
oom-signal-probe: run=1 fill=zero   total=16384MiB baseline=7344MiB M=512MiB fall=444MiB (0.87 M) recovery=484MiB (0.95 M)
oom-signal-probe: run=2 fill=zero   total=16384MiB baseline=7379MiB M=512MiB fall=467MiB (0.91 M) recovery=465MiB (0.91 M)
oom-signal-probe: run=1 fill=random total=16384MiB baseline=7376MiB M=512MiB fall=449MiB (0.88 M) recovery=492MiB (0.96 M)
oom-signal-probe: run=2 fill=random total=16384MiB baseline=7418MiB M=512MiB fall=460MiB (0.90 M) recovery=462MiB (0.90 M)
oom-signal-probe: run=3 fill=random total=16384MiB baseline=7420MiB M=512MiB fall=467MiB (0.91 M) recovery=470MiB (0.92 M)
```

**Compressible and incompressible pages give the same answer**: 0.87 and 0.91 against 0.88, 0.90 and 0.91.
So the supposition in ADR-0015 §7 is wrong, and the note there should be corrected. On a quiet Mac the
reading tracks held memory to about 0.9 M whatever the pages contain, and the spread that remains comes
from the rest of the system, not from what the test process holds: the three runs of the product's own
test ran while the machine was busier and gave 0.75, 0.72 and 0.44 against baselines of 6.88 to 6.92 GiB,
where these five ran at 7.34 to 7.42 GiB.

**This is the important finding of W4**, and it cuts both ways: the number is better than the team
believed, and the number was never the blocker.

### 3. `kern.memorystatus_level` did not move at all

The same five runs recorded the sysctl before, during and after. It read **80 every single time**, while
the reading PRISM uses moved by 444 to 467 MiB. A further run held 1 GiB of incompressible memory and
sampled the sysctl every two seconds: it stayed at 80 while free + inactive moved by 23 000 pages
(377 MiB). It is an integer percentage of a 16 GiB machine, so 512 MiB is 3 points and 1 GiB is 6, and
neither showed. Whatever it counts, it is coarser than what PRISM already reads — so even setting aside
that it is undocumented, it is not an improvement.



## The candidate signals, and whether Apple documents them

| Candidate | Documented? | Where | Verdict |
|---|---|---|---|
| `host_statistics64(HOST_VM_INFO64)` fields | the fields are, the sum is not | `mach/vm_statistics.h` documents each counter (`free_count` "# of pages free", `inactive_count` "# of pages inactive", `compressor_page_count`, `external_page_count`, `internal_page_count`, `purgeable_count`, `speculative_count` with the note that speculative pages are already inside `free_count`), and `vm_stat(1)` repeats them | No combination is documented as reclaimable or available. Apple names no "available memory" anywhere in these two sources. **Not usable as the basis of an automatic intervention.** |
| `kern.memorystatus_level` | **no** | no man page (`man -k memorystatus` finds nothing, and no page under `/usr/share/man` names it), no description from `sysctl -d` (it prints an empty string, where documented keys such as `vm.page_free_count` print "The number of pages which are free"), and no SDK header mentions it | It is what `memory_pressure(1)` prints as "System-wide memory free percentage" (observed: the tool printed 83 % while the sysctl read 83), so it is a real system-wide figure, and it is the closest thing macOS has to the signal OOM Guard wants. **An undocumented sysctl is not an acceptable basis for an automatic intervention** (the rule this work was given, and ADR-0015's "fails closed"). |
| `kern.memorystatus_vm_pressure_level` | **no** | the same: no man page, no `sysctl -d` description, not in the SDK headers | Same verdict. |
| The dispatch memory-pressure source | **yes** | `dispatch/source.h`: `DISPATCH_SOURCE_TYPE_MEMORYPRESSURE` with `DISPATCH_MEMORYPRESSURE_NORMAL`, `_WARN` and `_CRITICAL` | It is documented, but it delivers **levels, not an amount**. OOM-2 asks for "available physical memory, as a share of total and as an absolute number of bytes", and OOM-3's thresholds are percentages and an absolute floor. A three-valued level cannot drive them, and nothing in the specification allows replacing the signal with one. It could carry a *warning* in a later release; it cannot make macOS validated as §7 defines validated. |

## Decision B, and what the team should take from it

**Nothing in the product changes.** `HostPlatform.oomSignalStatus` keeps `UNVALIDATED` for macOS.
On macOS PRISM therefore offers no memory limit (`setMemoryLimit` answers `UNSUPPORTED`), every
automatic OOM switch is unavailable with that reason, and OOM Guard monitors, warns and logs. That
is what the Settings page and the OOM Guard page said when PRISM ran on this Mac, and the image
probe reported `oom-signal=UNVALIDATED`.

Recommendation: **stay UNVALIDATED**, and for a different reason than the one on record.

The blocker is not the number. On a quiet Mac the reading tracks held memory to about 0.9 M, with
compressible and incompressible pages alike, which would pass the threshold Windows and Linux are held
to. The blocker is that **Apple documents no amount-valued available-memory signal on macOS at all**.
ADR-0015 §7 asks for a signal that is "documented and checked"; this one is checked and is not
documented. Validating on `free + inactive` would mean basing a destructive automatic action — a force
kill, among others — on a sum Apple never defined as available memory and may change the meaning of in
any release, with nothing in PRISM's build able to notice. That is the opposite of a gate that fails
closed.

Three things the team should take from this beyond the decision:

1. **Correct the supposition in ADR-0015 §7.** It says the demo's compressible pages may be why the
   signal falls short. Measured here, they are not: incompressible pages give the same answer to two
   decimal places. The real cause of a low reading is how busy the rest of the machine is.
2. **The low CI figure (0.23 to 0.28 M) is about the CI runner, not about macOS.** A hosted runner is a
   virtual machine with little memory and a working set that moves under the test; this Mac gives three
   times that. If the team ever wants this number from CI, it needs a quiet runner and several runs, and
   it should still not be the basis of the decision.
3. **If macOS interventions are ever wanted**, the honest route is not a better reading of an undocumented
   number. It is the documented dispatch memory-pressure source, which would mean asking the product owner
   whether OOM Guard may act on a warn/critical *level* rather than on OOM-2's amount — a change to the
   specification, not to the platform layer. Nothing in this trip assumes that answer.
