package pl.kamtv;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.List;
import java.util.Map;

/**
 * Reads a timeshift recording the box is still writing. When I reach the end of what is on its disk so far
 * I do not report the end: I wait a moment and ask the box for the bytes written since, as long as the
 * recording runs. The player sees one endless stream that starts at the byte offset I was given.
 */
final class TsData implements DataSource {

    /** Is the box still writing this file? */
    interface Alive { boolean alive(); }

    private final DataSource up;
    private final long start;
    private final Alive alive;
    private Uri uri;
    private long pos;
    private boolean upOpen;
    private long idleSince;
    private int errors;

    TsData(DataSource up, long start, Alive alive) {
        this.up = up;
        this.start = start;
        this.alive = alive;
    }

    static DataSource.Factory factory(DataSource.Factory up, long start, Alive alive) {
        return () -> new TsData(up.createDataSource(), start, alive);
    }

    @Override public void addTransferListener(TransferListener l) { up.addTransferListener(l); }

    @Override public long open(DataSpec spec) throws IOException {
        uri = spec.uri;
        pos = start + spec.position;
        idleSince = 0;
        errors = 0;
        openUp();
        return C.LENGTH_UNSET;   // the file keeps growing
    }

    private void openUp() throws IOException {
        up.open(new DataSpec.Builder().setUri(uri).setPosition(pos).build());
        upOpen = true;
    }

    @Override public int read(byte[] buf, int off, int len) throws IOException {
        if (len == 0) return 0;
        while (true) {
            try {
                if (!upOpen) openUp();
                int n = up.read(buf, off, len);
                if (n != C.RESULT_END_OF_INPUT) {
                    pos += n;
                    idleSince = 0;
                    errors = 0;
                    return n;
                }
            } catch (InterruptedIOException e) {
                throw e;
            } catch (androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException e) {
                // 416: I asked from the very end of the file – nothing new yet, not an error
                if (e.responseCode != 416 && ++errors > 15) throw e;
            } catch (IOException e) {
                // a short network hiccup: try again; many in a row are a real error
                if (++errors > 15) throw e;
            }
            closeUp();
            // At the end of what the box has written so far: wait for more, while it records.
            long now = android.os.SystemClock.elapsedRealtime();
            if (idleSince == 0) idleSince = now;
            if (!alive.alive() && now - idleSince > 8000) return C.RESULT_END_OF_INPUT;
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            }
        }
    }

    private void closeUp() {
        if (!upOpen) return;
        upOpen = false;
        try { up.close(); } catch (IOException ignored) { }
    }

    @Override public Uri getUri() { return uri; }

    @Override public Map<String, List<String>> getResponseHeaders() { return up.getResponseHeaders(); }

    @Override public void close() { closeUp(); }
}
