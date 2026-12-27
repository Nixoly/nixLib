package dev.nixoly.nixlib.data;

import java.util.UUID;
import java.util.function.Consumer;

public interface DataLock {

    boolean tryAcquire(UUID id);

    boolean held(UUID id);

    void release(UUID id);

    void request(UUID id);

    void onRequest(Consumer<UUID> handOver);
}
