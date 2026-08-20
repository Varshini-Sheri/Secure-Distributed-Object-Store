package com.verdictfs.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.verdictfs.core.Fingerprint;
import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;
import com.verdictfs.server.dto.Dtos.FpccDto;
import com.verdictfs.server.dto.Dtos.FragmentDto;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * File-backed object store. Each server persists its fragment + FPCC as a
 * JSON file under dataDir, so data survives a restart (mount dataDir as a
 * Docker volume in production). The key is hashed to a filename because keys
 * contain '/' (e.g. "myfile.txt/chunk/0") and would otherwise need to create
 * nested directories.
 */
public final class ObjectStore {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path dir;

    public ObjectStore(String dataDir) {
        this.dir = Paths.get(dataDir);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Path pathFor(String key) {
        byte[] h = Fingerprint.sha256().digest(key.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : h) sb.append(String.format("%02x", b & 0xFF));
        return dir.resolve(sb + ".json");
    }

    /** What gets persisted per key: the fragment this node holds plus the shared FPCC. */
    public static final class StoredObject {
        public FragmentDto fragment;
        public FpccDto fpcc;

        public StoredObject() {}

        public StoredObject(FragmentDto fragment, FpccDto fpcc) {
            this.fragment = fragment;
            this.fpcc = fpcc;
        }
    }

    public synchronized void put(String key, Fragment fragment, FPCC fpcc) {
        StoredObject payload = new StoredObject(FragmentDto.from(fragment), FpccDto.from(fpcc));
        try {
            Files.writeString(pathFor(key), MAPPER.writeValueAsString(payload), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Returns the persisted fragment + fpcc, or null if this key was never stored. */
    public synchronized StoredObject get(String key) {
        Path p = pathFor(key);
        if (!Files.exists(p)) {
            return null;
        }
        try {
            return MAPPER.readValue(Files.readString(p, StandardCharsets.UTF_8), StoredObject.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public synchronized boolean delete(String key) {
        try {
            return Files.deleteIfExists(pathFor(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
