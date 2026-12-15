package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Measures the time spent waiting for the network (open + read) vs the total request time.<br/>
 * Filter: adb logcat -s STPerf
 */
public class TimingDataSource implements DataSource {
    private static final String TAG = "STPerf";
    private final DataSource mDataSource;
    private final String mEngine;
    private long mOpenStartMs;
    private long mOpenMs;
    private long mReadMs;
    private long mBytes;
    private boolean mIsMedia;

    public static class Factory implements DataSource.Factory {
        private final DataSource.Factory mFactory;
        private final String mEngine;

        public Factory(DataSource.Factory factory, String engine) {
            mFactory = factory;
            mEngine = engine;
        }

        @Override
        public DataSource createDataSource() {
            return new TimingDataSource(mFactory.createDataSource(), mEngine);
        }
    }

    private TimingDataSource(DataSource dataSource, String engine) {
        mDataSource = dataSource;
        mEngine = engine;
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        mDataSource.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        mIsMedia = dataSpec.uri != null && dataSpec.uri.toString().contains("videoplayback");
        mBytes = 0;
        mReadMs = 0;
        mOpenStartMs = SystemClock.elapsedRealtime();
        long result = mDataSource.open(dataSpec);
        mOpenMs = SystemClock.elapsedRealtime() - mOpenStartMs;
        if (mIsMedia && mOpenMs >= 50) {
            Log.i(TAG, "[net:" + mEngine + "] open " + mOpenMs + " ms (pos=" + dataSpec.position + ", len=" + dataSpec.length + ")");
        }
        return result;
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws IOException {
        int result;
        try {
            result = mDataSource.read(buffer, offset, readLength);
        } catch (IOException e) {
            if (mIsMedia) {
                Log.i(TAG, "[net:" + mEngine + "] read failed after " + mBytes / 1024 + " KB, elapsed "
                        + (SystemClock.elapsedRealtime() - mOpenStartMs) + " ms: " + e.getClass().getSimpleName() + " (will retry)");
            }
            throw e;
        }
        if (result > 0) {
            mBytes += result;
        }
        return result;
    }

    @Nullable
    @Override
    public Uri getUri() {
        return mDataSource.getUri();
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return mDataSource.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        mDataSource.close();
        mOpenStartMs = 0;
    }
}
