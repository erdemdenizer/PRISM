import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.spi.ToolProvider;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds the macOS application image and its zip (ADR-0020). Run by the Maven profile
 * {@code package-image-macos}; JDK only, source-launched, so nothing of it reaches the product.
 *
 * <p>It stops with a non-zero exit at the first problem. The checks here are static; what the
 * bundle really does is proved by {@code verify-image.sh}, and an image is accepted only when that
 * passes on a Mac with a logged-in desktop.
 */
public final class PackageImage {

    private static final Path SOURCE = Path.of("packaging", "macos");
    private static final Path TARGET = Path.of("target");
    private static final Path WORK = TARGET.resolve("package");

    /** The team's identifier. No personal name anywhere in the product or its branding. */
    private static final String BUNDLE_IDENTIFIER = "org.prism.srm";

    /** PRISM's icon for macOS, 16 to 1024 px (packaging/icons/README.md); the Dock and Finder show it. */
    private static final Path ICON = Path.of("packaging", "icons", "prism.icns");

    private static final List<String> LAUNCHERS = List.of("PRISM", "prism-demo");

    /**
     * The oldest macOS the bundle may claim. The launcher and the runtime jpackage produces from
     * this JDK declare {@code minos 11.0} in their {@code LC_BUILD_VERSION}, so Big Sur is the
     * floor; jpackage's own template writes 10.11, which would be a promise the binaries break.
     */
    private static final String MINIMUM_MACOS = "11.0";

    private PackageImage() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: PackageImage <version>");
        }
        if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("mac")) {
            throw new IllegalStateException("The macOS image is built on macOS (DEL-1: nothing is cross-built).");
        }
        String version = args[0];
        String bundleVersion = bundleVersion(version);
        boolean anyJdk = Boolean.getBoolean("prism.package.unverifiedJdk");
        String jdk = checkJdk(anyJdk);

        delete(WORK);
        Path input = WORK.resolve("input");
        Files.createDirectories(input);
        String mainJar = "prism-" + version + ".jar";
        Files.copy(TARGET.resolve(mainJar), input.resolve(mainJar));
        copyDependencies(input);

        Path demoProperties = WORK.resolve("prism-demo.properties");
        Files.writeString(
                demoProperties,
                Files.readString(SOURCE.resolve("prism-demo.properties")).replace("PRISM_MAIN_JAR", mainJar));

        List<String> modules = readModules();
        // The zip holds one folder, as the tar of Linux does: the bundle and the README beside it.
        Path folder = WORK.resolve("stage").resolve("PRISM");
        Files.createDirectories(folder);
        run(
                "jpackage",
                "--type",
                "app-image",
                "--name",
                "PRISM",
                "--app-version",
                bundleVersion,
                "--vendor",
                "Prism",
                "--mac-package-identifier",
                BUNDLE_IDENTIFIER,
                "--mac-package-name",
                "PRISM",
                "--icon",
                ICON.toString(),
                "--input",
                input.toString(),
                "--main-jar",
                mainJar,
                "--main-class",
                "prism.srm.app.Launcher",
                "--java-options",
                "--enable-native-access=ALL-UNNAMED",
                "--add-modules",
                String.join(",", modules),
                "--add-launcher",
                "prism-demo=" + demoProperties,
                "--dest",
                folder.toString(),
                "--temp",
                WORK.resolve("temp").toString());

        Path bundle = folder.resolve("PRISM.app");
        // Three corrections to the Info.plist jpackage writes, then the bundle is signed again
        // because changing the plist breaks the seal (ADR-0020):
        //   - CFBundleShortVersionString is the release the user reads; jpackage puts the build
        //     version in both keys, so the product's own version goes back here;
        //   - LSMinimumSystemVersion: jpackage writes 10.11, but the launcher this JDK produces
        //     declares minos 11.0 (LC_BUILD_VERSION), so the bundle must not claim to run on less;
        //   - NSMicrophoneUsageDescription: jpackage's template adds it, and PRISM never asks for
        //     the microphone. A system utility does not carry a purpose string it has no use for.
        plistBuddy(bundle, "Set :CFBundleShortVersionString " + version);
        plistBuddy(bundle, "Set :LSMinimumSystemVersion " + MINIMUM_MACOS);
        plistBuddy(bundle, "Delete :NSMicrophoneUsageDescription");
        // Apple documents NSHighResolutionCapable as a Boolean; jpackage writes the string "true".
        plistBuddy(bundle, "Delete :NSHighResolutionCapable");
        plistBuddy(bundle, "Add :NSHighResolutionCapable bool true");
        command(folder, "/usr/bin/codesign", "--force", "--sign", "-", bundle.toAbsolutePath().toString());
        Files.copy(SOURCE.resolve("README.txt"), folder.resolve("README.txt"));
        check(bundle, modules, version, bundleVersion);

        String arch = switch (System.getProperty("os.arch")) {
            case "aarch64" -> "arm64";
            case "x86_64" -> "x64";
            default -> System.getProperty("os.arch");
        };
        Path archive = WORK.resolve("prism-" + version + "-macos-" + arch + ".zip");
        // ditto keeps the bundle's symbolic links and execute bits, which a plain zip loses.
        //
        // --norsrc --noextattr is not a tidiness option, it is what makes the archive openable.
        // Without them ditto stores each file's extended attributes as a separate AppleDouble
        // "._name" entry, 172 of them for this bundle. Finder's unarchiver and plain unzip do not
        // understand those entries and write them out as real files INSIDE PRISM.app; they are not
        // in the signature's seal, so codesign then answers "a sealed resource is missing or
        // invalid" and macOS refuses the application with "is damaged ... move it to the Trash",
        // with no Open Anyway to offer. Measured on macOS 26.6.2 on 2026-11-30: a user who
        // downloaded the 1.0.0 archive could not open it at all. Nothing of the signature depends
        // on an extended attribute, and dropping them changes neither the links nor the modes.
        command(
                folder.getParent(),
                "/usr/bin/ditto",
                "-c",
                "-k",
                "--norsrc",
                "--noextattr",
                "--keepParent",
                folder.getFileName().toString(),
                archive.toAbsolutePath().toString());
        String sha = sha256(archive);
        Files.writeString(
                WORK.resolve(archive.getFileName() + ".sha256"),
                sha + "  " + archive.getFileName() + "\n",
                StandardCharsets.US_ASCII);

        probeJar();
        Files.writeString(WORK.resolve("BUILT_WITH.txt"), "Built with " + jdk + ".\n", StandardCharsets.US_ASCII);
        if (anyJdk) {
            Files.writeString(
                    WORK.resolve("JDK_NOT_VERIFIED.txt"),
                    "Built with " + jdk + ", which verified-jdk.txt does not name. Not deliverable.\n",
                    StandardCharsets.US_ASCII);
        }
        System.out.println("Bundle: " + bundle);
        System.out.println(
                "Archive: " + archive + " (" + Files.size(archive) / (1024 * 1024) + " MiB) sha256=" + sha);
    }

    /**
     * The version macOS takes as {@code CFBundleVersion}, which jpackage writes from {@code
     * --app-version}. Apple's key is a build version that must rise with every build, and jpackage
     * refuses a first number that is zero ("The first number in an app-version cannot be zero or
     * negative"), which the product's own 0.x versions are. While the product's major version is 0
     * the build version is 1 with the product's minor and patch, so it rises with the product; from
     * 1.0.0 on the two are the same, and the step down at that release is for the team to settle
     * then (ADR-0020). The release the user reads, {@code CFBundleShortVersionString}, always holds
     * the product's own version.
     * https://developer.apple.com/documentation/bundleresources/information-property-list/cfbundleversion
     */
    static String bundleVersion(String version) {
        String[] parts = version.split("\\.");
        if (parts.length == 0 || !parts[0].equals("0")) {
            return version;
        }
        parts[0] = "1";
        return String.join(".", parts);
    }

    /** The value of one key of the bundle's Info.plist, as PlistBuddy prints it. */
    private static String plistValue(Path bundle, String key) throws IOException {
        Process process = new ProcessBuilder(
                        "/usr/libexec/PlistBuddy",
                        "-c",
                        "Print :" + key,
                        bundle.resolve("Contents").resolve("Info.plist").toAbsolutePath().toString())
                .redirectErrorStream(true)
                .start();
        String value = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .strip();
        try {
            process.waitFor();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while reading " + key, interrupted);
        }
        return value;
    }

    private static void plistBuddy(Path bundle, String command) throws IOException, InterruptedException {
        command(
                bundle.getParent(),
                "/usr/libexec/PlistBuddy",
                "-c",
                command,
                bundle.resolve("Contents").resolve("Info.plist").toAbsolutePath().toString());
    }

    /**
     * A change of JDK makes the checks mandatory again (ADR-0020, as ADR-0017 does for Windows).
     * What jpackage produces on macOS and is not promised by its documentation: how the launcher
     * inside the bundle starts the JVM, what the Info.plist holds, and the ad-hoc signature.
     */
    private static String checkJdk(boolean anyJdk) throws IOException {
        Map<String, String> verified;
        try (Stream<String> lines = Files.lines(SOURCE.resolve("verified-jdk.txt"))) {
            verified = lines.filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .map(line -> line.split("=", 2))
                    .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1]));
        }
        String version = System.getProperty("java.version");
        String vendor = System.getProperty("java.vendor");
        boolean same = version.equals(verified.get("java.version")) && vendor.equals(verified.get("java.vendor"));
        String jdk = vendor + " " + version;
        if (!same && !anyJdk) {
            throw new IllegalStateException("This JDK is " + jdk + "; packaging/macos/verified-jdk.txt names "
                    + verified.get("java.vendor") + " " + verified.get("java.version")
                    + ". Build with -Dprism.package.unverifiedJdk=true, run verify-image.sh on the result, and"
                    + " update verified-jdk.txt only when it passes (ADR-0020).");
        }
        return jdk;
    }

    /** The class path gets the JavaFX jars for this platform; those without a classifier are empty stubs. */
    private static void copyDependencies(Path input) throws IOException {
        try (Stream<Path> jars = Files.list(TARGET.resolve("package-dependencies"))) {
            for (Path jar : (Iterable<Path>) jars::iterator) {
                String name = jar.getFileName().toString();
                if (!name.matches("javafx-[a-z]+-[0-9.]+\\.jar")) {
                    Files.copy(jar, input.resolve(name));
                }
            }
        }
    }

    private static List<String> readModules() throws IOException {
        try (Stream<String> lines = Files.lines(SOURCE.resolve("modules.txt"))) {
            return lines.filter(line -> !line.isBlank()).toList();
        }
    }

    private static void run(String tool, String... args) {
        ToolProvider provider =
                ToolProvider.findFirst(tool).orElseThrow(() -> new IllegalStateException("This JDK has no " + tool));
        int exit = provider.run(new PrintWriter(System.out, true), new PrintWriter(System.err, true), args);
        if (exit != 0) {
            throw new IllegalStateException(tool + " ended with " + exit);
        }
    }

    private static void command(Path directory, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).directory(directory.toFile()).inheritIO().start();
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IllegalStateException(String.join(" ", command) + " ended with " + exit);
        }
    }

    /** What can be told from the files of the bundle. */
    private static void check(Path bundle, List<String> modules, String version, String bundleVersion)
            throws Exception {
        Path contents = bundle.resolve("Contents");
        for (String launcher : LAUNCHERS) {
            Path binary = contents.resolve("MacOS").resolve(launcher);
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(binary);
            if (!permissions.contains(PosixFilePermission.OWNER_EXECUTE)) {
                throw new IllegalStateException(binary + " is not executable");
            }
            String cfg = Files.readString(contents.resolve("app").resolve(launcher + ".cfg"));
            if (cfg.contains(System.getProperty("user.home"))) {
                throw new IllegalStateException(launcher + ".cfg names the build user's home");
            }
        }
        String release = Files.readString(
                contents.resolve("runtime").resolve("Contents").resolve("Home").resolve("release"));
        for (String module : modules) {
            if (!release.contains(module)) {
                throw new IllegalStateException("The runtime lacks " + module);
            }
        }
        try (Stream<Path> files = Files.list(contents.resolve("app"))) {
            List<String> stubs = files.map(file -> file.getFileName().toString())
                    .filter(name -> name.matches("javafx-[a-z]+-[0-9.]+\\.jar"))
                    .toList();
            if (!stubs.isEmpty()) {
                throw new IllegalStateException("JavaFX stubs in the image: " + stubs);
            }
        }
        // Each key is read with PlistBuddy and compared with the value it must have, so a key with
        // the wrong value, or two keys swapped, is caught; at a 1.x.y release the product's version
        // and the bundle's build version are equal, and a check on the text alone could not tell.
        String plist = Files.readString(contents.resolve("Info.plist"));
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("CFBundleIdentifier", BUNDLE_IDENTIFIER);
        expected.put("CFBundleName", "PRISM");
        expected.put("CFBundleShortVersionString", version);
        expected.put("CFBundleVersion", bundleVersion);
        expected.put("LSMinimumSystemVersion", MINIMUM_MACOS);
        for (Map.Entry<String, String> entry : expected.entrySet()) {
            String read = plistValue(bundle, entry.getKey());
            if (!entry.getValue().equals(read)) {
                throw new IllegalStateException(
                        "Info.plist has " + entry.getKey() + "=" + read + ", not " + entry.getValue());
            }
        }
        if (!"true".equals(plistValue(bundle, "NSHighResolutionCapable"))) {
            throw new IllegalStateException("Info.plist does not say the bundle is high-resolution capable");
        }
        // The icon the bundle names must be PRISM's own, byte for byte: without --icon jpackage
        // puts its default there, and the Dock shows that instead.
        // Apple lets the key leave out the .icns extension.
        String iconFile = plistValue(bundle, "CFBundleIconFile");
        Path bundledIcon = contents.resolve("Resources").resolve(iconFile);
        if (!iconFile.endsWith(".icns")) {
            bundledIcon = contents.resolve("Resources").resolve(iconFile + ".icns");
        }
        if (iconFile.isBlank() || !Files.isRegularFile(bundledIcon)) {
            throw new IllegalStateException("Info.plist names no icon the bundle holds: " + iconFile);
        }
        if (!sha256(bundledIcon).equals(sha256(ICON))) {
            throw new IllegalStateException("The bundle's icon " + iconFile + " is not " + ICON);
        }
        if (plist.contains("NSMicrophoneUsageDescription")) {
            throw new IllegalStateException("Info.plist still asks for the microphone");
        }
        if (plist.contains(System.getProperty("user.home"))) {
            throw new IllegalStateException("Info.plist names the build user's home");
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (DigestInputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Test code that runs on the image's own runtime; never part of the bundle or the archive. */
    private static void probeJar() throws IOException {
        Path out = WORK.resolve("verification");
        Files.createDirectories(out);
        Path classes = TARGET.resolve("test-classes");
        List<String> entries;
        try (Stream<Path> files = Files.list(classes.resolve("prism").resolve("srm").resolve("app"))) {
            entries = files.map(file -> file.getFileName().toString())
                    .filter(name -> name.startsWith("ImageProbe"))
                    .map(name -> "prism/srm/app/" + name)
                    .toList();
        }
        if (entries.isEmpty()) {
            throw new IllegalStateException("No ImageProbe in target/test-classes: tests must be compiled.");
        }
        List<String> args = new ArrayList<>(
                List.of("--create", "--file", out.resolve("image-probe.jar").toString(), "-C", classes.toString()));
        args.addAll(entries.subList(0, 1));
        for (String entry : entries.subList(1, entries.size())) {
            args.addAll(List.of("-C", classes.toString(), entry));
        }
        run("jar", args.toArray(String[]::new));
        for (String script : List.of("verify-image.sh", "window-id.swift")) {
            Path copied = out.resolve(script);
            Files.copy(SOURCE.resolve(script), copied);
            if (script.endsWith(".sh")) {
                Files.setPosixFilePermissions(
                        copied, java.nio.file.attribute.PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
        // The master the verifier compares the bundle's icon with (icon-is-prisms), beside it.
        Files.copy(ICON, out.resolve("prism.icns"));
    }

    private static void delete(Path folder) throws IOException {
        if (!Files.exists(folder)) {
            return;
        }
        Files.walkFileTree(folder, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
