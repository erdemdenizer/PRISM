package prism.srm;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.module.ModuleFinder;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What ADR-0017 binds and a build can see without packaging: the modules of the image, the launcher key,
 * and the rules around it. What the image really does is {@code verify-image.ps1}.
 */
class PackagingConfigTest {

    private static final Path WINDOWS = Path.of("packaging", "windows");

    private static List<String> modules() throws IOException {
        return Files.readAllLines(WINDOWS.resolve("modules.txt")).stream()
                .filter(line -> !line.isBlank())
                .toList();
    }

    private static String text(String name) throws IOException {
        return Files.readString(WINDOWS.resolve(name));
    }

    /** The list itself, so that a name elsewhere in the script does not count as a mandatory check. */
    private static String mandatoryList() throws IOException {
        String verifier = text("verify-image.ps1");
        int start = verifier.indexOf("$mandatory = @(");
        assertThat(start).as("the verifier has a list of mandatory checks").isNotNegative();
        return verifier.substring(start, verifier.indexOf("\n)\n", start));
    }

    /** ADR-0018: the Linux image has the runtime of the Windows image, jdk.localedata included. */
    @Test
    void theLinuxImageHasTheModulesOfTheWindowsImage() throws IOException {
        List<String> linux = Files.readAllLines(Path.of("packaging", "linux", "modules.txt")).stream()
                .filter(line -> !line.isBlank())
                .toList();

        assertThat(linux).containsExactlyElementsOf(modules());
    }

    /** ADR-0020: the macOS image has the runtime of the Windows and Linux images. */
    @Test
    void theMacosImageHasTheModulesOfTheWindowsImage() throws IOException {
        List<String> macos = Files.readAllLines(Path.of("packaging", "macos", "modules.txt")).stream()
                .filter(line -> !line.isBlank())
                .toList();

        assertThat(macos).containsExactlyElementsOf(modules());
    }

    /** ADR-0020: what was not proved refuses the macOS image as a failure does. */
    @Test
    void theMacosVerdictRefusesWhatWasNotProved() throws IOException {
        String verifier = Files.readString(Path.of("packaging", "macos", "verify-image.sh"));

        assertThat(verifier)
                .contains("if [ \"$fails\" = 0 ] && [ \"$untested\" = 0 ]; then echo \"verdict: ACCEPTED\"")
                .contains("[ \"$fails\" = 0 ] && [ \"$untested\" = 0 ]\n");
        assertThat(Files.readString(Path.of("packaging", "macos", "PackageImage.java")))
                .contains("check(bundle, modules, version, bundleVersion);")
                .contains("The macOS image is built on macOS");
    }

    /**
     * ADR-0020: the bundle carries the team's identifier, the product's own version where the user
     * reads it, the floor the binaries really have, and no purpose string PRISM has no use for.
     */
    @Test
    void theMacosBundleIsDescribedAsTheProductIs() throws IOException {
        String tool = Files.readString(Path.of("packaging", "macos", "PackageImage.java"));

        assertThat(tool)
                .contains("BUNDLE_IDENTIFIER = \"org.prism.srm\"")
                .contains("MINIMUM_MACOS = \"11.0\"")
                .contains("Set :CFBundleShortVersionString ")
                .contains("Delete :NSMicrophoneUsageDescription")
                .contains("Add :NSHighResolutionCapable bool true")
                .contains("\"/usr/bin/codesign\", \"--force\", \"--sign\", \"-\"")
                .contains("\"/usr/bin/ditto\"")
                .contains("\"--keepParent\"");
    }

    /**
     * Every image carries PRISM's own icon (packaging/icons/README.md), the format its system
     * reads: without {@code --icon} jpackage puts its default in the taskbar or the Dock. The macOS
     * tool and verifier also check that the bundle's icon is the master, byte for byte.
     */
    @Test
    void everyImageCarriesPrismsIcon() throws IOException {
        Map<String, String> icons = Map.of("windows", "prism.ico", "linux", "prism.png", "macos", "prism.icns");
        for (Map.Entry<String, String> icon : icons.entrySet()) {
            assertThat(Path.of("packaging", "icons", icon.getValue())).isRegularFile();
            assertThat(Files.readString(Path.of("packaging", icon.getKey(), "PackageImage.java")))
                    .as(icon.getKey())
                    .contains("\"--icon\"")
                    .contains("\"" + icon.getValue() + "\"");
        }
        assertThat(Files.readString(Path.of("packaging", "macos", "PackageImage.java")))
                .contains("CFBundleIconFile");
        assertThat(Files.readString(Path.of("packaging", "macos", "verify-image.sh")))
                .contains("check icon-is-prisms");
    }

    /**
     * ADR-0020: jpackage refuses an app-version whose first number is zero, and Apple's
     * CFBundleVersion is a build version that must rise. While the product's major version is 0 the
     * bundle's build version is 1 with the product's minor and patch.
     *
     * <p>The rule lives in a source-launched tool that no build step compiles, so this test
     * compiles it and calls it: a typo anywhere in the tool fails the build on every system
     * instead of waiting for the next packaging run on a Mac. The two siblings could be compiled
     * the same way; this change adds it for the file it brings.
     */
    @Test
    void theBundleBuildVersionIsNeverZeroAndRisesWithTheProduct(@TempDir Path classes) throws Exception {
        Method rule = compiled(classes, Path.of("packaging", "macos", "PackageImage.java"), "bundleVersion");

        assertThat(rule.invoke(null, "0.1.0")).isEqualTo("1.1.0");
        assertThat(rule.invoke(null, "0.2.7")).isEqualTo("1.2.7");
        assertThat(rule.invoke(null, "1.0.0")).isEqualTo("1.0.0");
        assertThat(rule.invoke(null, "2.3.4")).isEqualTo("2.3.4");
        // Known and deliberate (ADR-0020): at the 1.0 release the build version steps down from
        // 1.x.y to the product's own, which Apple's "must rise" does not allow. It is written down
        // rather than solved, and this pins that the team meets it when the product reaches 1.1.0.
        assertThat(rule.invoke(null, "1.1.0")).isEqualTo(rule.invoke(null, "0.1.0"));
    }

    /** Compiles a source-launched packaging tool and hands back one of its static methods. */
    private static Method compiled(Path into, Path source, String method) throws Exception {
        int exit = ToolProvider.findFirst("javac")
                .orElseThrow(() -> new IllegalStateException("This JDK has no javac"))
                .run(System.out, System.err, "-d", into.toString(), source.toString());
        assertThat(exit).as("javac on %s", source).isZero();
        try (URLClassLoader loader =
                new URLClassLoader(new URL[] {into.toUri().toURL()}, PackagingConfigTest.class.getClassLoader())) {
            Method found = loader.loadClass("PackageImage").getDeclaredMethod(method, String.class);
            found.setAccessible(true);
            return found;
        }
    }

    /**
     * ADR-0020: the plist is corrected before the bundle is signed again, and the archive is made
     * after that. A set of {@code contains} cannot see order, and the wrong order breaks the seal
     * of every delivered bundle, so the order is pinned by position.
     */
    @Test
    void theBundleIsSignedAfterItsPlistIsCorrectedAndArchivedAfterThat() throws IOException {
        String tool = Files.readString(Path.of("packaging", "macos", "PackageImage.java"));

        int lastEdit = tool.lastIndexOf("plistBuddy(bundle, ");
        int sign = tool.indexOf("\"/usr/bin/codesign\"");
        int archive = tool.indexOf("\"/usr/bin/ditto\"");
        assertThat(lastEdit).as("the plist is edited").isNotNegative();
        assertThat(sign).as("the bundle is signed after the last plist edit").isGreaterThan(lastEdit);
        assertThat(archive).as("the archive is made after the signing").isGreaterThan(sign);
    }

    /** The verifier is 280 lines of shell no build step reads; at least it must parse. */
    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void theMacosVerifierIsValidShell() throws Exception {
        Process bash = new ProcessBuilder("/bin/bash", "-n", "packaging/macos/verify-image.sh")
                .redirectErrorStream(true)
                .start();
        String output = new String(bash.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(bash.waitFor()).as("bash -n said: %s", output).isZero();
    }

    /**
     * ADR-0020: the archive must carry no AppleDouble entries. Without {@code --norsrc
     * --noextattr} ditto stores every file's extended attributes as a separate {@code ._name}
     * entry; Finder's unarchiver writes those out as real files inside the bundle, they are not in
     * the signature's seal, and macOS then refuses the application as damaged with no Open Anyway
     * to offer. Measured on macOS 26.6.2 on 2026-11-30, where it stopped a downloaded 1.0.0 from
     * opening at all, and hidden until then because the verifier unpacked with ditto, the one
     * unarchiver that consumes those entries. {@code verify-image.sh} now proves it on a real
     * archive; this keeps the flags and that scenario from being dropped.
     */
    @Test
    void theArchiveCarriesNoAppleDoubleEntries() throws IOException {
        assertThat(Files.readString(Path.of("packaging", "macos", "PackageImage.java")))
                .contains("\"--norsrc\"")
                .contains("\"--noextattr\"");
        assertThat(Files.readString(Path.of("packaging", "macos", "verify-image.sh")))
                .contains("check no-appledouble-in-the-bundle")
                .contains("check signature-survives-a-double-click")
                // It has to unpack with something that behaves as Finder does, never with ditto.
                .contains("unzip -q \"$archive\"");
    }

    /** ADR-0020: the Info.plist is checked key by key with the value each must have, not by text. */
    @Test
    void theBundleDescriptionIsCheckedWithItsValues() throws IOException {
        String tool = Files.readString(Path.of("packaging", "macos", "PackageImage.java"));

        assertThat(tool)
                .contains("expected.put(\"CFBundleShortVersionString\", version);")
                .contains("expected.put(\"CFBundleVersion\", bundleVersion);")
                .contains("expected.put(\"LSMinimumSystemVersion\", MINIMUM_MACOS);")
                .contains("String read = plistValue(bundle, entry.getKey());");
        assertThat(Files.readString(Path.of("packaging", "macos", "verify-image.sh")))
                .contains("check plist-CFBundleShortVersionString")
                .contains("check plist-CFBundleVersion")
                .contains("check plist-no-microphone");
    }

    /** ADR-0018: what was not proved refuses the Linux image as a failure does. */
    @Test
    void theLinuxVerdictRefusesWhatWasNotProved() throws IOException {
        String verifier = Files.readString(Path.of("packaging", "linux", "verify-image.sh"));

        assertThat(verifier)
                .contains("if [ \"$fails\" = 0 ] && [ \"$untested\" = 0 ]; then echo \"verdict: ACCEPTED\"")
                .contains("[ \"$fails\" = 0 ] && [ \"$untested\" = 0 ]\n");
        assertThat(Files.readString(Path.of("packaging", "linux", "PackageImage.java")))
                .contains("check(image, modules);")
                .contains("The Linux image is built on Linux");
    }

    /** Nothing fails without jdk.localedata: Turkish numbers silently format as 1,234,567. */
    @Test
    void theImageKeepsTheLocaleDataAndWhatTheApplicationNeeds() throws IOException {
        assertThat(modules())
                .contains(
                        "jdk.localedata",
                        "java.base",
                        "java.desktop",
                        "java.logging",
                        "java.management",
                        "java.xml",
                        "jdk.management",
                        "jdk.unsupported")
                .doesNotHaveDuplicates();
    }

    @Test
    void everyModuleOfTheImageExistsInThisJdk() throws IOException {
        assertThat(modules())
                .allSatisfy(module -> assertThat(ModuleFinder.ofSystem().find(module))
                        .as(module)
                        .isPresent());
    }

    @Test
    void bothLaunchersAreToldNotToRestartAndTheToolChecksThatTheKeyStillExists() throws IOException {
        String tool = text("PackageImage.java");

        assertThat(tool)
                .contains("NO_RESTART = \"win.norestart=true\"")
                .contains("addNoRestart(image.resolve(\"app\").resolve(\"PRISM.cfg\"));")
                .contains("addNoRestart(image.resolve(\"app\").resolve(\"prism-demo.cfg\"));")
                .contains("check(image, modules);")
                .contains("does not name");
    }

    /**
     * ADR-0017 for Windows and ADR-0020 for macOS: a change of JDK makes the checks mandatory
     * again, and the tool refuses any JDK the file does not name. Linux has no such file by
     * design (ADR-0018: it guards an undocumented launcher key the Linux image does not use).
     */
    @ParameterizedTest
    @ValueSource(strings = {"windows", "macos"})
    void anotherJdkIsRefusedUntilItHasBeenVerified(String system) throws IOException {
        Path folder = Path.of("packaging", system);

        assertThat(Files.readString(folder.resolve("verified-jdk.txt")))
                .containsPattern("(?m)^java\\.version=\\d")
                .contains("java.vendor=");
        assertThat(Files.readString(folder.resolve("PackageImage.java")))
                .contains("String jdk = checkJdk(anyJdk);")
                .contains("if (!same && !anyJdk)")
                .contains("JDK_NOT_VERIFIED.txt");
    }

    /** ADR-0018: Linux deliberately has no JDK gate, so nobody adds one without changing the record. */
    @Test
    void theLinuxImageHasNoJdkGate() {
        assertThat(Path.of("packaging", "linux", "verified-jdk.txt")).doesNotExist();
    }

    /** K11: the conditions under which the undocumented key is accepted stay mandatory checks. */
    @Test
    void theMandatoryChecksOfTheOwnerStayInTheVerifier() throws IOException {
        assertThat(mandatoryList())
                .contains(
                        // One real process.
                        "'single-process/no-child-prism'",
                        "'single-process/one-prism-process'",
                        "'single-process/jvm-from-the-image'",
                        "'demo-native/demo-is-one-process'",
                        // Its own process: the window offers nothing (CAP-2), the service refuses (SAFE-2).
                        "'single-process/own-process-alive-and-running'",
                        "'single-process/ui-own-row-actions-disabled'",
                        "'single-process/ui-own-row-says-why'",
                        "'single-process/ui-own-row-menu-disabled'",
                        "'probe/safe2-CHANGE_PRIORITY-refused'",
                        "'probe/safe2-SUSPEND-refused'",
                        "'probe/safe2-END_TASK-refused'",
                        "'probe/safe2-FORCE_KILL-refused'",
                        "'probe/safe2-MANAGE-refused'",
                        // Native limits, measured.
                        "'demo-native/cpu-applied-measured'",
                        "'demo-native/cpu-removed-measured'",
                        "'demo-native/memory-reported-native'",
                        "'demo-native/close-clears-native-cpu'",
                        "'memory-enforced/allocation-refused-at-the-limit'",
                        "'memory-enforced/committed-within-the-limit'",
                        "'memory-enforced/allocation-goes-on-after-removal'",
                        "'memory-clears-at-close/allocation-goes-on-after-close'",
                        // Second launch and closing.
                        "'single-process/second-launch-shows-dialog'",
                        "'single-process/second-launch-exits'",
                        "'single-process/second-launch-one-main-window'",
                        "'closing/never-two-running'",
                        // Shutdown and recovery.
                        "'emulated-close/held-at-close'",
                        "'emulated-close/no-thread-left-suspended'",
                        "'user-suspension/stays-suspended-after-close'",
                        "'user-suspension/next-start-resumes-nothing'",
                        "'hard-kill-native/limit-stays-after-kill'",
                        "'hard-kill-native/next-start-changes-nothing'",
                        "'emulated-hard-kill/killed-while-holding'",
                        "'emulated-hard-kill/next-start-resumes-nothing'",
                        "'ctrl-c/signal-while-held'",
                        "'ctrl-c/hook-released-the-limiter'",
                        "'ctrl-c/hook-left-the-users'",
                        // LIFE-5 when the console closes (milestone 13).
                        "'console-close/close-while-held'",
                        "'console-close/console-close-ends-prism'",
                        "'console-close/hook-released-the-limiter'",
                        "'console-close/hook-left-the-users'",
                        // Ctrl+C to the demo while PRISM limits it (milestone 13).
                        "'demo-ctrl-c/limited-before'",
                        "'demo-ctrl-c/ctrl-c-ends-demo'",
                        "'demo-ctrl-c/prism-goes-on'",
                        "'demo-ctrl-c/prism-noticed'",
                        "'demo-ctrl-c/close-ends'",
                        // Process control on the demo, from the window (milestone 13).
                        "'process-control/priority-changed'",
                        "'process-control/suspended'",
                        "'process-control/resumed'",
                        "'process-control/runs-after-resume'",
                        "'process-control/end-task-honest'",
                        "'process-control/force-kill-enter-declines'",
                        "'process-control/force-kill-escape-declines'",
                        "'process-control/force-kill-ends-demo'",
                        "'process-control/force-kill-logged'",
                        "'process-control/close-ends'",
                        // OOM Guard acting on the demo (milestone 13).
                        "'oom-guard/suspended-at-emergency'",
                        "'oom-guard/action-logged'",
                        "'oom-guard/close-ends'",
                        "'oom-guard/close-releases-the-hold'",
                        "'oom-guard/load-is-back'",
                        // OOM Guard holding the demo when PRISM is killed (milestone 13).
                        "'oom-hard-kill/killed-while-holding'",
                        "'oom-hard-kill/next-start-resumes-nothing'",
                        "'oom-hard-kill/next-start-lists-it'",
                        "'oom-hard-kill/resume-offered'",
                        "'oom-hard-kill/resumed-after-check'",
                        // The keyboard (WP5).
                        "'keyboard/routes-come-back'",
                        "'keyboard/every-stop-named'",
                        "'keyboard/focus-visible'",
                        "'keyboard/context-menu-by-keyboard'",
                        "'keyboard/arrows-move-in-menu'",
                        "'keyboard/escape-closes-menu'",
                        // Modules and locale.
                        "'probe/localedata-module'",
                        "'probe/turkish-number'");
    }

    /**
     * A check that was not carried out refuses the image like one that failed, and a host alone accepts
     * nothing: both ran on the machine with a JDK beside them.
     */
    @Test
    void theVerdictRefusesWhatWasNotProvedAndOnlyACleanRunAccepts() throws IOException {
        assertThat(text("verify-image.ps1"))
                .contains("@('FAIL', 'BLOCKED', 'NOT TESTED') -contains $script:Outcomes[$_]")
                .contains("$proved = $missing.Count -eq 0 -and $unproved.Count -eq 0")
                .contains("elseif (-not $proved) { 'IMAGE NOT ACCEPTED' }")
                .contains("elseif ($Environment -eq 'clean') { 'IMAGE ACCEPTED' }")
                .contains("$mandatory += 'environment/no-jdk'")
                .contains("if ($proved -and -not $Scenarios.Count) { exit 0 } else { exit 1 }");
    }

    /** Windows PowerShell reads a file without a BOM in the ANSI code page. */
    @Test
    void theVerifierIsPlainAscii() throws IOException {
        assertThat(text("verify-image.ps1").chars()).allMatch(character -> character < 128);
    }
}
