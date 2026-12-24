package com.maruseron.zeron.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

/// Host-side metadata result for `zeron.fs.Path.metadata` and `Path.linkMetadata`.
///
/// Kind values match the Zeron `PathKind` order: 0 regular file, 1 directory, 2 symbolic link,
/// and 3 other. Accessed and created times are reported unavailable when the host supplies a null
/// or epoch-zero value.
public final class PathMetadataSupport {
    private final int kind;
    private final long size;
    private final boolean readable;
    private final boolean writable;
    private final boolean executable;
    private final long modifiedSeconds;
    private final int modifiedNanoseconds;
    private final boolean hasAccessed;
    private final long accessedSeconds;
    private final int accessedNanoseconds;
    private final boolean hasCreated;
    private final long createdSeconds;
    private final int createdNanoseconds;

    private PathMetadataSupport(final int kind,
                                final long size,
                                final boolean readable,
                                final boolean writable,
                                final boolean executable,
                                final long modifiedSeconds,
                                final int modifiedNanoseconds,
                                final Instant accessed,
                                final Instant created) {
        this.kind = kind;
        this.size = size;
        this.readable = readable;
        this.writable = writable;
        this.executable = executable;
        this.modifiedSeconds = modifiedSeconds;
        this.modifiedNanoseconds = modifiedNanoseconds;
        this.hasAccessed = accessed != null;
        this.accessedSeconds = accessed == null ? 0L : accessed.getEpochSecond();
        this.accessedNanoseconds = accessed == null ? 0 : accessed.getNano();
        this.hasCreated = created != null;
        this.createdSeconds = created == null ? 0L : created.getEpochSecond();
        this.createdNanoseconds = created == null ? 0 : created.getNano();
    }

    public static PathMetadataSupport read(final Path path, final boolean followLinks)
            throws IOException {
        final BasicFileAttributes attributes = followLinks
                ? Files.readAttributes(path, BasicFileAttributes.class)
                : Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        final int kind = attributes.isRegularFile() ? 0
                : attributes.isDirectory() ? 1
                : attributes.isSymbolicLink() ? 2
                : 3;
        final Instant modified = attributes.lastModifiedTime().toInstant();
        return new PathMetadataSupport(
                kind,
                attributes.size(),
                Files.isReadable(path),
                Files.isWritable(path),
                Files.isExecutable(path),
                modified.getEpochSecond(),
                modified.getNano(),
                presentInstant(attributes.lastAccessTime()),
                presentInstant(attributes.creationTime()));
    }

    private static Instant presentInstant(final FileTime time) {
        if (time == null) return null;
        final Instant instant = time.toInstant();
        if (instant.getEpochSecond() == 0L && instant.getNano() == 0) return null;
        return instant;
    }

    public int kind() {
        return kind;
    }

    public long size() {
        return size;
    }

    public boolean readable() {
        return readable;
    }

    public boolean writable() {
        return writable;
    }

    public boolean executable() {
        return executable;
    }

    public long modifiedSeconds() {
        return modifiedSeconds;
    }

    public int modifiedNanoseconds() {
        return modifiedNanoseconds;
    }

    public boolean hasAccessed() {
        return hasAccessed;
    }

    public long accessedSeconds() {
        return accessedSeconds;
    }

    public int accessedNanoseconds() {
        return accessedNanoseconds;
    }

    public boolean hasCreated() {
        return hasCreated;
    }

    public long createdSeconds() {
        return createdSeconds;
    }

    public int createdNanoseconds() {
        return createdNanoseconds;
    }
}
