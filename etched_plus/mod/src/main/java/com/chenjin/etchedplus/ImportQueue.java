package com.chenjin.etchedplus;

import com.chenjin.etchedplus.OnlineMedia.Failure;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

final class ImportQueue {
    private final int slots, limit;
    private final Map<UUID,Ticket> running = new HashMap<>();
    private final Map<UUID,Ticket> waiting = new LinkedHashMap<>();
    private boolean stopped;

    ImportQueue(int slots, int limit) { this.slots = slots; this.limit = limit; }

    final class Ticket implements AutoCloseable {
        final UUID owner;
        final long deadline;
        volatile long attemptDeadline;
        volatile boolean cancelled;
        SourceHealth.Plan plan;
        volatile BooleanSupplier sourceValid=()->true;
        CompletableFuture<Void> writer=CompletableFuture.completedFuture(null);
        private Future<?> binaryCheck;

        synchronized void cancel() {
            cancelled = true;
            if (binaryCheck!=null) binaryCheck.cancel(false);
        }

        // The updater can be busy downloading a shared binary. Stop waiting without killing that update.
        <T> T awaitBinary(Future<T> check) throws Exception {
            try {
                synchronized (this) { binaryCheck = check; }
                return check.get(remaining(),TimeUnit.NANOSECONDS);
            } catch (TimeoutException ex) { throw new Failure("timeout"); }
            catch (CancellationException ex) { throw new Failure("cancelled"); }
            catch (ExecutionException ex) {
                if (ex.getCause() instanceof Failure failure) throw failure;
                throw ex;
            } finally {
                synchronized (this) { binaryCheck = null; }
                check.cancel(false);
            }
        }

        Ticket(UUID owner, long deadline) { this.owner = owner; this.deadline = attemptDeadline = deadline; }

        long remaining() throws Failure {
            if (!sourceValid.getAsBoolean()) throw new Failure("disabled");
            if (cancelled) throw new Failure("cancelled");
            long left = attemptDeadline - System.nanoTime();
            if (left <= 0) throw new Failure("timeout");
            return left;
        }

        public void close() {
            synchronized (ImportQueue.this) {
                running.remove(owner,this);
                waiting.remove(owner,this);
                ImportQueue.this.notifyAll();
            }
        }
    }

    synchronized Ticket acquire(UUID owner, long deadline, BooleanSupplier valid) throws Failure, InterruptedException {
        return acquire(owner,deadline,valid,n -> {});
    }

    synchronized Ticket acquire(UUID owner,long deadline,BooleanSupplier valid,java.util.function.IntConsumer queued)
            throws Failure, InterruptedException {
        if (stopped || !valid.getAsBoolean()) throw new Failure("cancelled");
        cancel(owner);
        var ticket = new Ticket(owner,deadline);
        if ((running.size() >= slots || running.containsKey(owner) || !waiting.isEmpty()) && waiting.size() >= limit)
            throw new Failure("busy");
        waiting.put(owner,ticket);
        try {
            while (true) {
                long left = ticket.remaining();
                if (running.size() < slots && !running.containsKey(owner) && waiting.values().iterator().next()==ticket) {
                    waiting.remove(owner);
                    running.put(owner,ticket);
                    notifyAll();
                    return ticket;
                }
                int position = 0;
                for (var t : waiting.values()) {
                    position++;
                    if (t == ticket) break;
                }
                queued.accept(position);
                TimeUnit.NANOSECONDS.timedWait(this,left);
            }
        } catch (Failure | InterruptedException ex) {
            ticket.close();
            throw ex;
        }
    }

    synchronized int queued() { return waiting.size(); }

    synchronized void cancel(UUID owner) {
        var pending = waiting.remove(owner);
        if (pending != null) pending.cancel();
        var active = running.get(owner);
        if (active != null) active.cancel();
        notifyAll();
    }

    synchronized void stop() {
        stopped = true;
        running.values().forEach(Ticket::cancel);
        waiting.values().forEach(Ticket::cancel);
        waiting.clear();
        notifyAll();
    }
}
