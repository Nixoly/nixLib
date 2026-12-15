package dev.nixoly.nixlib.scheduler;

public interface ScheduledTask {

    ScheduledTask CANCELLED = new ScheduledTask() {
        @Override
        public void cancel() {
        }

        @Override
        public boolean isCancelled() {
            return true;
        }

        @Override
        public boolean isRunning() {
            return false;
        }
    };

    void cancel();

    boolean isCancelled();

    boolean isRunning();
}
