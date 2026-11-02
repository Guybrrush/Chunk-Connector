package com.chunkconnector.client;

import javax.annotation.Nullable;

import com.chunkconnector.network.ChunkDebugPayload;

// The latest grid the server sent, or null when the overlay is off.
//
// Null IS the off switch. The server stops sending the moment the overlay is turned off, and the
// client forgets on the next world change, so there is no second piece of state that could
// disagree about whether the thing is on.
public final class ClientChunkDebug {

    @Nullable
    private static ChunkDebugPayload latest;

    public static void accept(ChunkDebugPayload payload) {
        latest = payload;
    }

    @Nullable
    public static ChunkDebugPayload latest() {
        return latest;
    }

    public static void clear() {
        latest = null;
    }

    private ClientChunkDebug() {
    }
}
