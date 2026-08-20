package com.verdictfs.server.dto;

import com.verdictfs.protocol.Messages.FPCC;
import com.verdictfs.protocol.Messages.Fragment;

import java.util.ArrayList;
import java.util.List;

/**
 * Data-transfer objects for the VerdictFS HTTP API.
 *
 * These are the JSON-facing types Jackson (de)serializes. Fields are plain
 * camelCase - Jackson already base64-encodes byte[] (and List<byte[]>) by
 * default, so no custom serializer is needed. Each DTO converts to/from the
 * framework-free protocol types in com.verdictfs.protocol.Messages, which the
 * core logic operates on.
 */
public final class Dtos {

    private Dtos() {}

    // ------------------------------------------------------------------
    // FPCC
    // ------------------------------------------------------------------

    public static final class FpccDto {
        public List<byte[]> cc = new ArrayList<>();
        public List<byte[]> fp = new ArrayList<>();

        public FpccDto() {}

        public static FpccDto from(FPCC fpcc) {
            FpccDto d = new FpccDto();
            d.cc = new ArrayList<>(fpcc.cc);
            d.fp = new ArrayList<>(fpcc.fp);
            return d;
        }

        public FPCC toModel() {
            return new FPCC(new ArrayList<>(cc), new ArrayList<>(fp));
        }
    }

    // ------------------------------------------------------------------
    // Fragment
    // ------------------------------------------------------------------

    public static final class FragmentDto {
        public int index;
        public byte[] data;
        public int originalLen;

        public FragmentDto() {}

        public static FragmentDto from(Fragment f) {
            FragmentDto d = new FragmentDto();
            d.index = f.index;
            d.data = f.data;
            d.originalLen = f.originalLen;
            return d;
        }

        public Fragment toModel() {
            return new Fragment(index, data, originalLen);
        }
    }

    // ------------------------------------------------------------------
    // Client -> Server
    // ------------------------------------------------------------------

    public static final class DisperseRequest {
        public String key;
        public FragmentDto fragment;
        public FpccDto fpcc;
    }

    public static final class RetrieveResponse {
        public String key;
        public FragmentDto fragment;   // null when stored=false
        public FpccDto fpcc;           // null when stored=false
        public boolean stored;
    }

    // ------------------------------------------------------------------
    // Server <-> Server
    // ------------------------------------------------------------------

    public static final class EchoMessage {
        public int senderId;
        public String key;
        public byte[] fpccDigest;

        public EchoMessage() {}

        public EchoMessage(int senderId, String key, byte[] fpccDigest) {
            this.senderId = senderId;
            this.key = key;
            this.fpccDigest = fpccDigest;
        }
    }

    public static final class ReadyMessage {
        public int senderId;
        public String key;
        public byte[] fpccDigest;

        public ReadyMessage() {}

        public ReadyMessage(int senderId, String key, byte[] fpccDigest) {
            this.senderId = senderId;
            this.key = key;
            this.fpccDigest = fpccDigest;
        }
    }

    // ------------------------------------------------------------------
    // Status / health
    // ------------------------------------------------------------------

    public static final class StatusResponse {
        public String key;
        public boolean stored;
        public int echoCount;
        public int readyCount;
        public boolean verified;
    }

    public static final class HealthResponse {
        public int serverId;
        public String status = "ok";
    }
}
