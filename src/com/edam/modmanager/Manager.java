package com.edam.modmanager;

import com.edam.modmanager.registry.ModRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Manages the installation and uninstallation of game mods. Handles file copying, deletion, backup
 * restoration, and the registry of installed mods.
 *
 * @author Edam
 */
public class Manager {

    private final Path gameRoot;
    private final Path backupRoot;
    private final Path modDir;
    private final ModRegistry modRegistry;
    private final Path manifests;

    private int nRemoved = 0;
    private int nSkipped = 0;
    private int nCopied = 0;

    public Manager(final Path gameRoot, final Path modDir, final Path backupRoot,
                   Path recordPath) throws IOException {
        this.gameRoot = gameRoot;
        this.backupRoot = backupRoot;
        this.modDir = modDir;
        this.modRegistry = new ModRegistry(recordPath, gameRoot);
        this.manifests = recordPath.getParent().resolve("manifests");
    }

    /**
     * Installs a mod by copying its files into the game directory and registering it as installed.
     * If the mod is already installed, no changes are made.
     *
     * @param mod the path to the mod directory
     * @return an {@link Output} containing the installation results or indicating that the mod is
     * already installed
     * @throws IOException if an I/O error occurs during installation
     */
    public Output installMod(Path mod) throws IOException {
        if (!modRegistry.isModInstalled(mod)) {
            copyFiles(mod);
            modRegistry.registerMod(mod);
            return new Output("Add", nRemoved, nSkipped, nCopied);
        }
        return new Output(Output.Status.ALREADY_INSTALLED, "This mod is already installed.");
    }

    /**
     * Uninstalls a mod while preserving files belonging to other installed mods. Restores previous
     * mod versions or original game files when available. Allows the user to cancel if missing mod
     * directories are detected.
     *
     * @param mod the path to the mod directory
     * @return an {@link Output} containing the uninstallation result or cancellation status
     * @throws IOException if an I/O error occurs during uninstallation
     */
    public Output uninstallMod(Path mod) throws IOException {
        if (uninstallFiles(mod)) {
            modRegistry.unregisterMod(mod);
            deleteModManifest(mod);
            return new Output("Remove", nRemoved, nSkipped, nCopied);
        }
        return new Output(Output.Status.CANCELED, "Uninstallation canceled.");
    }

    private void deleteModManifest(Path mod) throws IOException {
        Files.deleteIfExists(getModManifest(mod));
    }

    private boolean uninstallFiles(Path modToRemove) throws IOException {
        List<String> missingMods = new ArrayList<>();
        Map<String, Set<Path>> missingModFiles = null;
        List<String> installedModNames = new ArrayList<>(modRegistry.getInstalledMods());
        for (String installedModName : installedModNames) {
            if (!Files.isDirectory(modToRemove.getParent().resolve(installedModName))) {
                missingMods.add(installedModName);
            }
        }

        Collections.reverse(installedModNames);

        if (!missingMods.isEmpty()) {
            if (!confirmUninstallation(missingMods)) return false;
            missingModFiles = loadMissingModFiles(missingMods);
        }

        if (missingMods.contains(modToRemove.getFileName().toString())) {
            uninstallFilesFromManifest(modToRemove, installedModNames, missingModFiles);
        } else {
            uninstallFilesRecursively(modToRemove, modToRemove, installedModNames, missingModFiles);
        }

        return true;
    }

    private boolean confirmUninstallation(List<String> missingMods) {
        Scanner scanner = new Scanner(System.in);
        System.out.println("WARNING: The following installed mods have missing directories:");
        System.out.println();
        for (String missingMod : missingMods) {
            System.out.println("- " + missingMod);
        }
        System.out.println();
        System.out.println("Continuing may result in incorrect file restoration.");
        System.out.println(
                "The Mod Manager will attempt to recover using the available mods, backups, and manifests:");
        System.out.println("1. Continue anyway");
        System.out.println("2. Cancel uninstallation");
        System.out.print("Choose an option (1 or 2): ");
        String decision = scanner.nextLine();

        while (!decision.equals("1") && !decision.equals("2")) {
            System.out.print("Invalid option. Please enter 1 or 2: ");
            decision = scanner.nextLine();
        }

        return decision.equals("1");
    }

    private Map<String, Set<Path>> loadMissingModFiles(List<String> missingModNames) throws
            IOException {
        Map<String, Set<Path>> filesByMod = new HashMap<>();
        Path gameManifestsDir = manifests.resolve(gameRoot.getFileName());

        for (String modName : missingModNames) {
            Path manifestPath = gameManifestsDir.resolve(modName + ".manifest");

            Set<Path> filePaths = Files.readAllLines(manifestPath)
                    .stream()
                    .map(Path::of)
                    .collect(Collectors.toSet());

            filesByMod.put(modName, filePaths);
        }

        return filesByMod;
    }

    /**
     * Recursively traverses the mod directory and processes each file for uninstallation. Delegates
     * individual file handling to {@code uninstallFile()}.
     *
     * @param currentPath       the current file or directory being processed
     * @param modToRemove       the root directory of the mod being uninstalled
     * @param installedModNames the names of installed mods in reverse installation order, from
     *                          newest to oldest
     * @param missingModFiles   a map associating missing mod names with their relative file paths,
     *                          or {@code null} if no mod directories are missing
     * @throws IOException if an I/O error occurs during file processing
     */
    private void uninstallFilesRecursively(Path currentPath, Path modToRemove,
                                           List<String> installedModNames,
                                           Map<String, Set<Path>> missingModFiles) throws
            IOException {
        if (Files.isDirectory(currentPath)) {
            try (Stream<Path> stream = Files.list(currentPath)) {
                for (Path subfile : stream.toList()) {
                    uninstallFilesRecursively(subfile, modToRemove, installedModNames,
                            missingModFiles);
                }
            }
        } else {
            uninstallFile(currentPath, modToRemove, installedModNames, missingModFiles);
        }
    }

    /**
     * Processes the files of a mod whose directory is missing, using its manifest to identify the
     * files that need to be uninstalled. Delegates individual file handling to
     * {@code uninstallFile()}.
     *
     * @param modToRemove       the root path of the mod being uninstalled
     * @param installedModNames the names of installed mods in reverse installation order, from
     *                          newest to oldest
     * @param missingModFiles   a map associating missing mod names with sets of their relative file
     *                          paths
     * @throws IOException if an I/O error occurs during file processing
     */
    private void uninstallFilesFromManifest(Path modToRemove, List<String> installedModNames,
                                            Map<String, Set<Path>> missingModFiles) throws
            IOException {
        Set<Path> files = missingModFiles.get(modToRemove.getFileName().toString());
        for (Path file : files) {
            uninstallFile(modToRemove.resolve(file), modToRemove, installedModNames,
                    missingModFiles);
        }
    }

    /**
     * Processes the uninstallation of a single mod file, resolving conflicts with other installed
     * mods according to their installation order. Preserves files overridden by newer mods,
     * restores files from the most recently installed older mod when available, or restores the
     * original game file from the backup. Deletes the file if no replacement is available. Uses
     * manifests to identify files belonging to mods whose directories are missing.
     *
     * @param currentPath       the path of the file being processed
     * @param modToRemove       the root directory of the mod being uninstalled
     * @param installedModNames the names of installed mods in reverse installation order, from
     *                          newest to oldest
     * @param missingModFiles   a map associating missing mod names with sets of their relative file
     *                          paths, or {@code null} if no mod directories are missing
     * @throws IOException if an I/O error occurs during file processing
     */
    private void uninstallFile(Path currentPath, Path modToRemove, List<String> installedModNames,
                               Map<String, Set<Path>> missingModFiles) throws IOException {
        Path gameFile = mapModFileTo(currentPath, Source.SOURCE_GAME);
        boolean passedTargetMod = false;
        boolean fileResolved = false;
        Path relativePath = modToRemove.relativize(currentPath);
        for (String installedModName : installedModNames) {
            if (!installedModName.equals(modToRemove.getFileName().toString())) {
                Path otherModDir = modToRemove.getParent().resolve(installedModName);
                Path otherModFile = otherModDir.resolve(relativePath);
                if (Files.isRegularFile(otherModFile)) {
                    fileResolved = true;
                    // Newer mods take priority; otherwise, restore the latest older mod's file.
                    if (passedTargetMod) {
                        copyFile(otherModFile, gameFile);
                    }
                    break;
                } else if (missingModFiles != null &&
                        missingModFiles.containsKey(installedModName)) {
                    Set<Path> files = missingModFiles.get(installedModName);

                    if (files.contains(relativePath) && !passedTargetMod) {
                        // A newer missing mod has priority. Keep the current game file.
                        fileResolved = true;
                        break;
                    }
                }
            } else {
                passedTargetMod = true;
            }
        }

        // No other mod uses this file: restore the original or delete it.
        if (!fileResolved) {
            Path backupFile = mapModFileTo(currentPath, Source.SOURCE_BACKUP);
            if (Files.isRegularFile(backupFile)) {
                copyFile(backupFile, gameFile);
            } else {
                deleteFile(gameFile);
                deleteDirectoryIfEmpty(gameFile.getParent());
            }
        }
    }

    private Path mapModFileTo(Path modFile, Source source) {
        Path relativePath = modDir.relativize(modFile);

        return switch (source) {
            case SOURCE_MOD -> modFile;
            case SOURCE_GAME -> gameRoot.resolve(relativePath);
            case SOURCE_BACKUP -> backupRoot.resolve(relativePath);
        };
    }

    private void deleteDirectoryIfEmpty(Path dir) throws IOException {
        if (Files.exists(dir)) {
            try (Stream<Path> stream = Files.list(dir)) {
                if (stream.findAny().isEmpty()) {
                    deleteFile(dir);
                }
            }
        }
    }

    private void deleteFile(Path gameFile) throws IOException {
        boolean deleted = Files.deleteIfExists(gameFile);
        if (deleted) {
            nRemoved++;
        } else {
            nSkipped++;
        }
        System.out.printf("%s - %s%n", gameRoot.relativize(gameFile),
                deleted ? "removed" : "NOT removed or doesn't exist");
    }

    private void copyFiles(Path modFile) throws IOException {
        Path modManifest = getModManifest(modFile);
        Files.createDirectories(modManifest.getParent());
        Files.writeString(modManifest, "", StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING);
        copyFilesRecursively(modFile, Source.SOURCE_MOD, modManifest);
    }

    private Path getModManifest(Path mod) {
        Path dir = manifests.resolve(gameRoot.getFileName());
        return dir.resolve(mod.getFileName() + ".manifest");
    }

    private void copyFilesRecursively(Path modFile, Source source, Path modManifest) throws
            IOException {
        if (Files.isDirectory(modFile)) {
            try (Stream<Path> stream = Files.list(modFile)) {
                for (Path subfile : stream.toList()) {
                    copyFilesRecursively(subfile, source, modManifest);
                }
            }
        } else {
            Path sourceFile = mapModFileTo(modFile, source); // source
            Path gameFile = mapModFileTo(modFile, Source.SOURCE_GAME); // destination
            if (gameFile != null && sourceFile != null && Files.exists(sourceFile)) {
                copyFile(sourceFile, gameFile);
                Files.writeString(modManifest, modDir.relativize(modFile) + System.lineSeparator(),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }
    }

    private void copyFile(Path sourceFile, Path gameFile) throws IOException {
        Files.createDirectories(gameFile.getParent());
        Files.copy(sourceFile, gameFile, StandardCopyOption.REPLACE_EXISTING);

        System.out.printf("%s >> %s%n", sourceFile, gameRoot.relativize(gameFile));

        nCopied++;
    }
}