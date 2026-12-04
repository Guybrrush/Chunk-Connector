package com.chunkconnector.client;

import javax.annotation.Nullable;

import com.chunkconnector.network.ChunkDebugPayload;

// The latest grid the server sent, or null when there isn't one to draw.
//
// Two separate things can empty it, because the overlay reports live state and a stale grid that
// still looks live is worse than nothing: the server saying stop, and the server going quiet.
public final class ClientChunkDebug {

    // The server sends every five ticks. A grid older than this means the updates have stopped
    // arriving for some reason nobody announced - a dropped connection, a stalled server, the mod
    // gone from under us - and whatever is on screen has stopped being true.
    private static final long STALE_AFTER_MS = 1500L;

    @Nullable
    private static ChunkDebugPayload latest;
    private static long receivedAt;

    public static void accept(ChunkDebugPayload payload) {
        if (!payload.shown()) {
            latest = null;
            return;
        }
        latest = payload;
        receivedAt = System.currentTimeMillis();
    }

    @Nullable
    public static ChunkDebugPayload latest() {
        if (latest != null && System.currentTimeMillis() - receivedAt > STALE_AFTER_MS) {
            latest = null;
        }
        return latest;
    }

    public static void clear() {
        latest = null;
    }

    private ClientChunkDebug() {
    }
}
