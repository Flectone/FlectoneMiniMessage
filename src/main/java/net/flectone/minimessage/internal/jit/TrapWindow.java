package net.flectone.minimessage.internal.jit;

/**
 * Immutable per-trap-reason sliding window snapshot tracking total traps, burst count,
 * and fast-execution watermark at the previous trap.
 */
record TrapWindow(int total, int burst, long lastFastMark) {
}
