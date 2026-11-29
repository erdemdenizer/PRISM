package prism.srm.platform;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;
import prism.srm.domain.OomSignalStatus;
import prism.srm.platform.linux.LinuxDeviceLayers;
import prism.srm.platform.linux.LinuxProcessController;
import prism.srm.platform.linux.LinuxScopeLimiter;
import prism.srm.platform.linux.LinuxUserFolders;
import prism.srm.platform.macos.MacosDeviceLayers;
import prism.srm.platform.macos.MacosProcessController;
import prism.srm.platform.macos.MacosUserFolders;
import prism.srm.platform.oshi.OshiHost;
import prism.srm.platform.windows.WindowsConsoleClose;
import prism.srm.platform.windows.WindowsDiskLayers;
import prism.srm.platform.windows.WindowsJobLimiter;
import prism.srm.platform.windows.WindowsProcessController;
import prism.srm.platform.windows.WindowsProcessCpuTimes;
import prism.srm.platform.windows.WindowsProcessVirtualSizes;
import prism.srm.platform.windows.WindowsUserFolders;
import prism.srm.platform.windows.WindowsWindowChrome;

/**
 * Entry point to the operating-system boundary and its composition root. It detects the running
 * system once, creates the implementations of the platform interfaces for it, and hands them out,
 * so nothing outside this package names an implementation package.
 *
 * <p>One instance is created at start-up and kept. It owns the long-lived objects of the
 * implementations, so every source it hands out shares them.
 *
 * <p>The public static methods other than {@link #create} answer what must be known before that
 * instance exists and before logging is set up: they query nothing but system properties and the
 * environment, and neither they nor what they return use a logger.
 */
public final class HostPlatform {

    private final OshiHost oshi;
    private final ProcessController processController;
    private final ResourceLimiter resourceLimiter;

    private HostPlatform(OshiHost oshi, ProcessController processController, ResourceLimiter resourceLimiter) {
        this.oshi = oshi;
        this.processController = processController;
        this.resourceLimiter = resourceLimiter;
    }

    /**
     * Detects the running system and creates its implementations. This queries the operating
     * system: call it off the JavaFX Application Thread.
     */
    public static HostPlatform create() {
        HostSystem system = HostSystem.current();
        // Where the system has no source of device layers (an unsupported system), every disk and
        // interface stays UNKNOWN, and the totals of the Overview stay unknown with them.
        LinuxDeviceLayers linuxLayers = system == HostSystem.LINUX ? new LinuxDeviceLayers() : null;
        MacosDeviceLayers macosLayers = system == HostSystem.MACOS ? new MacosDeviceLayers() : null;
        DiskLayerSource diskLayers = switch (system) {
            case WINDOWS -> new WindowsDiskLayers();
            case LINUX -> linuxLayers;
            case MACOS -> macosLayers;
            case OTHER -> Map::of;
        };
        // Windows tells an interface's layer through OSHI's connector flag and is not asked.
        NetworkLayerSource networkLayers = switch (system) {
            case LINUX -> linuxLayers;
            case MACOS -> macosLayers;
            case WINDOWS, OTHER -> Map::of;
        };
        // Only Windows needs a source of its own for virtual sizes; elsewhere it is never asked.
        ProcessVirtualSizeSource virtualSizes =
                system == HostSystem.WINDOWS ? new WindowsProcessVirtualSizes() : Map::of;
        // OSHI's lookup of one process builds its maps of every process on Windows, so the
        // processor time of one process comes from the system there; elsewhere OSHI reads one.
        Optional<ProcessCpuTimeSource> cpuTimes =
                system == HostSystem.WINDOWS ? Optional.of(new WindowsProcessCpuTimes()) : Optional.empty();
        OshiHost oshi = new OshiHost(system, diskLayers, networkLayers, virtualSizes, cpuTimes);
        return new HostPlatform(
                oshi, controllerFor(system, oshi::bootTimeSeconds), limiterFor(system, oshi::bootTimeSeconds));
    }

    /**
     * The controller of other processes the system gets. Making one touches nothing native: the
     * Linux and macOS controllers load their libraries and probe the system on first use. A system
     * PRISM has no controller for gets one that reports every action as unavailable.
     *
     * @param bootTimeSeconds the boot time the process listing computes start times from, which
     *     the Linux controller computes them from too
     */
    static ProcessController controllerFor(HostSystem system, LongSupplier bootTimeSeconds) {
        return switch (system) {
            case WINDOWS -> new WindowsProcessController();
            case LINUX -> new LinuxProcessController(bootTimeSeconds);
            case MACOS -> new MacosProcessController();
            case OTHER -> new UnavailableProcessController();
        };
    }

    /**
     * The native limiter the system gets (milestone 10): Job Objects on Windows; on Linux the systemd
     * scope limiter of milestone 12 for desktop applications, which moves a process into a scope only
     * with the user's consent for that request, and reports native limits unavailable, with the
     * reason, where the system cannot provide them (ADR-0016, K16 lifted on 2026-11-28); elsewhere a
     * limiter that reports native limits as unavailable, with the reason, so that the limit service
     * runs the emulated CPU limit (LIM-7). The Windows limiter touches nothing native until first use.
     * The Linux one queries the system when it is made: it reads {@code /proc} and the cgroup files,
     * loads libsystemd and asks the systemd user manager over the user bus what it can provide
     * (read-only, at most {@code LinuxScopeLimiter.PROBE_BOUND}), so this runs, with {@link #create},
     * on the start-up thread {@code srm-startup}, never on the JavaFX Application Thread.
     */
    static ResourceLimiter limiterFor(HostSystem system, LongSupplier bootTimeSeconds) {
        return switch (system) {
            case WINDOWS -> new WindowsJobLimiter();
            // K16 lifted on 2026-11-28 by the product owner, after the desktop validation recorded in
            // docs/evidence/k16-desktop-validation-2026-11-28.md (ADR-0016, amendment of that date): desktop
            // applications in their own app.slice scopes, the user's consent per request, every other rule kept.
            case LINUX -> LinuxScopeLimiter.desktop(bootTimeSeconds);
            case MACOS, OTHER -> UnavailableResourceLimiter.here();
        };
    }

    /**
     * Whether OOM Guard's memory readings are validated on the running system (ADR-0015 §7): the
     * available physical memory and the resident memory of a process. Reads nothing.
     */
    public static OomSignalStatus oomSignalStatus() {
        return oomSignalStatus(HostSystem.current());
    }

    /**
     * Fails closed: a system is validated only on reviewed evidence (ADR-0015 §7).
     *
     * <ul>
     *   <li>Windows: "available" is the standby, free and zero page lists (PERFORMANCE_INFORMATION),
     *       and the resident memory is the working set. Both are checked: the working set in milestone
     *       5, and both signals by the tests of milestone 11, run on Windows 11.
     *   <li>Linux: {@code MemAvailable} (proc_meminfo(5)) and the resident set of a process. Both
     *       are checked by the milestone 11 tests in CI on Linux, outside any memory-limited cgroup;
     *       the evidence was reviewed and accepted in 2026-11 (ADR-0015 §7,
     *       docs/evidence/m11-linux-oom-signal-7f5ab11.md). A container's own memory limit is not
     *       seen (a known limit of the gate).
     *   <li>macOS: OSHI reads free plus inactive pages, which Apple does not define as available
     *       memory. In CI that reading fell by only about a quarter of the memory a process took.
     *   <li>Another system: not validated.
     * </ul>
     *
     * Monitoring, warnings and the log work everywhere; only automatic interventions need a validated
     * system.
     */
    static OomSignalStatus oomSignalStatus(HostSystem system) {
        return switch (system) {
            case WINDOWS, LINUX -> OomSignalStatus.VALIDATED;
            case MACOS, OTHER -> OomSignalStatus.UNVALIDATED;
        };
    }

    /** Returns the per-user folders of the running system. Does not throw. */
    public static UserFolders userFolders() {
        return userFolders(HostSystem.current(), System::getenv, home(System.getProperty("user.home", "")));
    }

    /**
     * LIFE-5: runs {@code release} when the console this process runs in is closed, before the system
     * ends the process; on Windows the JVM's shutdown hooks may not get that far. Only Windows needs and
     * has it; the packaged application has no console, so there it is never called. The release must be
     * bounded well below the five seconds the system waits by default.
     *
     * @return whether such a handler is in place
     */
    public static boolean onConsoleClose(Runnable release) {
        return switch (HostSystem.current()) {
            case WINDOWS -> WindowsConsoleClose.register(release);
            case LINUX, MACOS, OTHER -> false;
        };
    }

    /**
     * The colors of the frame the system draws around the application's windows (UI redesign): Windows
     * from build 22000 lets them be set; elsewhere the frame stays as the system draws it. Making one
     * touches nothing native; the Windows one checks the build on first use.
     */
    public static WindowChrome windowChrome() {
        return switch (HostSystem.current()) {
            case WINDOWS -> new WindowsWindowChrome();
            case LINUX, MACOS, OTHER -> WindowChrome.UNAVAILABLE;
        };
    }

    /**
     * Returns the home folder as a path. A value the file system cannot express as a path gives
     * the empty path, which stands for the working directory: this runs before logging exists,
     * so a failure here could not be reported and would end the application without a trace.
     */
    static Path home(String userHome) {
        try {
            return Path.of(userHome);
        } catch (InvalidPathException unusable) {
            return Path.of("");
        }
    }

    static UserFolders userFolders(HostSystem system, UnaryOperator<String> environment, Path home) {
        return switch (system) {
            case WINDOWS -> new WindowsUserFolders(environment, home);
            case LINUX -> new LinuxUserFolders(environment, home);
            case MACOS -> new MacosUserFolders(home);
            case OTHER -> new HomeFolderUserFolders(home);
        };
    }

    /**
     * Describes the detected system for the log: the family PRISM selected its implementations
     * for, and the system properties it was detected from.
     */
    public static String systemDescription() {
        return systemDescription(
                HostSystem.current(),
                System.getProperty("os.name", ""),
                System.getProperty("os.version", ""),
                System.getProperty("os.arch", ""));
    }

    static String systemDescription(HostSystem system, String osName, String osVersion, String osArch) {
        String family = switch (system) {
            case WINDOWS -> "Windows";
            case LINUX -> "Linux";
            case MACOS -> "macOS";
            case OTHER -> "unsupported system";
        };
        return family + " (os.name=" + osName + ", os.version=" + osVersion + ", os.arch=" + osArch + ")";
    }

    /** Returns the source of system metrics; the same instance on every call. */
    public SystemMetricsSource systemMetricsSource() {
        return oshi.systemMetricsSource();
    }

    /** Returns the source of process readings; the same instance on every call. */
    public ProcessSource processSource() {
        return oshi.processSource();
    }

    /** Returns the controller of other processes; the same instance on every call. */
    public ProcessController processController() {
        return processController;
    }

    /** Returns the native limiter; the same instance on every call. */
    public ResourceLimiter resourceLimiter() {
        return resourceLimiter;
    }
}
