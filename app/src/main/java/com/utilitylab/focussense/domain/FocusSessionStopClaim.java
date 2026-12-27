package com.utilitylab.focussense.domain;

/** One terminal owner and two-event admission release, shared by timer, STOP and destruction. */
public final class FocusSessionStopClaim {
    private boolean claimed;
    private boolean persisted;
    private boolean destroyed;
    private boolean released;

    public synchronized boolean tryClaim() {
        if (claimed || destroyed) return false;
        claimed = true;
        return true;
    }

    public synchronized boolean isClaimed() {
        return claimed;
    }

    public synchronized boolean isDestroyed() {
        return destroyed;
    }

    public synchronized boolean finishPersistence() {
        if (!claimed) return false;
        persisted = true;
        return takeRelease();
    }

    public synchronized boolean finishDestruction() {
        destroyed = true;
        return takeRelease();
    }

    private boolean takeRelease() {
        if (!claimed || !persisted || !destroyed || released) return false;
        released = true;
        return true;
    }
}
