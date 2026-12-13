package io.github.rakshitsharma0402.dataorbit.ingestion.application;

import io.github.rakshitsharma0402.dataorbit.execution.api.JobRun;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Reads the staged bytes for one job step: checks between chunks whether the attempt must stop
 * (specification 04, section 5) and reports the measured share of bytes read as progress.
 */
final class AttemptStream extends FilterInputStream {

    /** Thrown from a read when the attempt was asked to stop; nothing after it is read. */
    static final class StopRequested extends IOException {
        private static final long serialVersionUID = 1L;

        StopRequested() {
            super("the attempt was asked to stop");
        }
    }

    private final JobRun run;
    private final long total;
    private long read;
    private int lastPercent = -1;

    AttemptStream(InputStream in, JobRun run, long total) {
        super(in);
        this.run = run;
        this.total = total;
        report();
    }

    @Override
    public int read() throws IOException {
        checkStop();
        int b = super.read();
        if (b >= 0) {
            advance(1);
        }
        return b;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        checkStop();
        int n = super.read(buffer, offset, length);
        if (n > 0) {
            advance(n);
        }
        return n;
    }

    @Override
    public long skip(long n) throws IOException {
        checkStop();
        long skipped = super.skip(n);
        advance(skipped);
        return skipped;
    }

    private void checkStop() throws StopRequested {
        if (run.stopRequested().isPresent()) {
            throw new StopRequested();
        }
    }

    private void advance(long n) {
        read += n;
        report();
    }

    private void report() {
        int percent = total <= 0 ? 100 : (int) Math.min(100, read * 100 / total);
        if (percent != lastPercent) {
            lastPercent = percent;
            run.progress(percent);
        }
    }
}
