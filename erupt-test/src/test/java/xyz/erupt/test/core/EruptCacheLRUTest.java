package xyz.erupt.test.core;

import org.junit.jupiter.api.Test;
import xyz.erupt.core.cache.EruptCacheLRU;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EruptCacheLRUTest {

    private static final int SIZE = 1000;

    private static final long TTL = 60_000;

    @Test
    void keysAreWalkedWhileOthersReadAndWrite() {
        EruptCacheLRU<Integer> cache = new EruptCacheLRU<>(SIZE);
        for (int i = 0; i < SIZE; i++) cache.put(String.valueOf(i), i, TTL);
        // a read moves the key to the end of the list, so it changes what is walked as much as a write
        CompletableFuture<Void> others = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < SIZE * 200; i++) {
                cache.get(String.valueOf(i % SIZE));
                if (i % 10 == 0) cache.put(String.valueOf(i % SIZE), i, TTL);
            }
        });
        do assertEquals(SIZE, cache.keySet().stream().filter(it -> !it.isEmpty()).count());
        while (!others.isDone());
        others.join();
    }

}
