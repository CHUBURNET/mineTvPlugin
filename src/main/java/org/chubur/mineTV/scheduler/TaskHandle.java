package org.chubur.mineTV.scheduler;

/** Handle of a scheduled task. */
@FunctionalInterface
public interface TaskHandle {

    /** A handle that does nothing. */
    TaskHandle NONE = () -> {
    };

    /** Cancels the task if it has not run yet / stops repeating. */
    void cancel();
}
