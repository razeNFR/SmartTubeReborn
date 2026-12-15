package com.liskovsoft.smartyoutubetv2.common.exoplayer.other;

import android.net.Uri;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.upstream.TransferListener;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Anti-throttling & UMP-error recovery wrapper inspired by Morphe's SpoofVideoStreamsPatch:
 * 1. Caps plain GET videoplayback requests to 9.5 MB per HTTP range to avoid YouTube's ~10 MB server throttle cliff.
 * 2. Detects unexpected UMP_PART_SABR_ERROR (varint 44) on plain streams and retries immediately without &ump=1.
 */
public final class RangeCapDataSource implements DataSource {
    private static final String TAG = "STPerf";
    /** Just below YouTube's 10 MB per-request throttling cliff. */
    public static final long MAX_RANGE_BYTES = 9_500_000L;
    private static final int UMP_PART_SABR_ERROR = 44;

    private final DataSource mUpstream;

    private DataSpec mOriginalSpec;
    private boolean mChunkingActive;
    private long mNextPosition;
    private long mTotalRemaining; // C.LENGTH_UNSET if unbounded
    private long mCurrentChunkTarget;
    private long mCurrentChunkRead;
    private boolean mCheckUmpErrorOnFirstRead;
    private boolean mUmpRetryAttempted;

    public static final class Factory implements DataSource.Factory {
        private final DataSource.Factory mUpstreamFactory;

        public Factory(DataSource.Factory upstreamFactory) {
            mUpstreamFactory = upstreamFactory;
        }

        @Override
        public DataSource createDataSource() {
            return new RangeCapDataSource(mUpstreamFactory.createDataSource());
        }
    }

    public RangeCapDataSource(DataSource upstream) {
        mUpstream = upstream;
    }

    @Override
    public void addTransferListener(TransferListener transferListener) {
        mUpstream.addTransferListener(transferListener);
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        mOriginalSpec = dataSpec;
        mChunkingActive = false;
        mCheckUmpErrorOnFirstRead = false;
        mUmpRetryAttempted = false;
        mCurrentChunkRead = 0;
        mCurrentChunkTarget = 0;

        boolean isPlainVideoPlayback = dataSpec.httpMethod == DataSpec.HTTP_METHOD_GET
                && dataSpec.uri != null
                && dataSpec.uri.toString().contains("videoplayback");

        if (!isPlainVideoPlayback) {
            return mUpstream.open(dataSpec);
        }

        boolean needsChunking = dataSpec.length == C.LENGTH_UNSET || dataSpec.length > MAX_RANGE_BYTES;
        if (!needsChunking) {
            long len = mUpstream.open(dataSpec);
            mCheckUmpErrorOnFirstRead = isUmpContentType(mUpstream.getResponseHeaders());
            return len;
        }

        mChunkingActive = true;
        mNextPosition = dataSpec.position;
        mTotalRemaining = dataSpec.length;

        openNextChunk();
        return mTotalRemaining != C.LENGTH_UNSET ? mTotalRemaining : C.LENGTH_UNSET;
    }

    private void openNextChunk() throws IOException {
        long chunkLength = mTotalRemaining == C.LENGTH_UNSET
                ? MAX_RANGE_BYTES
                : Math.min(mTotalRemaining, MAX_RANGE_BYTES);

        DataSpec chunkSpec = new DataSpec(
                mOriginalSpec.uri,
                mOriginalSpec.httpMethod,
                mOriginalSpec.httpBody,
                mNextPosition,
                mNextPosition,
                chunkLength,
                mOriginalSpec.key,
                mOriginalSpec.flags,
                mOriginalSpec.httpRequestHeaders
        );

        mCurrentChunkTarget = chunkLength;
        mCurrentChunkRead = 0;
        mUpstream.open(chunkSpec);
        mCheckUmpErrorOnFirstRead = isUmpContentType(mUpstream.getResponseHeaders());
    }

    @Override
    public int read(byte[] buffer, int offset, int readLength) throws IOException {
        if (readLength == 0) {
            return 0;
        }

        int bytesRead = mUpstream.read(buffer, offset, readLength);

        if (mCheckUmpErrorOnFirstRead) {
            mCheckUmpErrorOnFirstRead = false;
            if (bytesRead > 0 && (buffer[offset] & 0xFF) == UMP_PART_SABR_ERROR && !mUmpRetryAttempted) {
                Uri strippedUri = stripUmpParam(mOriginalSpec.uri);
                if (strippedUri != null) {
                    Log.w(TAG, "[net] UMP_PART_SABR_ERROR on plain stream, retrying without &ump=1");
                    mUmpRetryAttempted = true;
                    closeQuietly();
                    mOriginalSpec = mOriginalSpec.withUri(strippedUri);
                    if (mChunkingActive) {
                        openNextChunk();
                    } else {
                        mUpstream.open(mOriginalSpec);
                    }
                    bytesRead = mUpstream.read(buffer, offset, readLength);
                }
            }
        }

        if (!mChunkingActive) {
            return bytesRead;
        }

        if (bytesRead != C.RESULT_END_OF_INPUT) {
            mCurrentChunkRead += bytesRead;
            mNextPosition += bytesRead;
            if (mTotalRemaining != C.LENGTH_UNSET) {
                mTotalRemaining -= bytesRead;
            }
            return bytesRead;
        }

        // End of current sub-range chunk
        if (mTotalRemaining == 0 || mCurrentChunkRead < mCurrentChunkTarget) {
            return C.RESULT_END_OF_INPUT;
        }

        closeQuietly();
        try {
            openNextChunk();
        } catch (HttpDataSource.InvalidResponseCodeException e) {
            if (e.responseCode == 416) {
                // Reached exact end of resource on chunk boundary
                return C.RESULT_END_OF_INPUT;
            }
            throw e;
        }

        int nextRead = mUpstream.read(buffer, offset, readLength);
        if (nextRead != C.RESULT_END_OF_INPUT) {
            mCurrentChunkRead += nextRead;
            mNextPosition += nextRead;
            if (mTotalRemaining != C.LENGTH_UNSET) {
                mTotalRemaining -= nextRead;
            }
        }
        return nextRead;
    }

    private static boolean isUmpContentType(@Nullable Map<String, List<String>> headers) {
        if (headers == null || headers.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            String key = entry.getKey();
            if (key != null && "content-type".equalsIgnoreCase(key) && entry.getValue() != null) {
                for (String value : entry.getValue()) {
                    if (value != null && value.contains("application/vnd.yt-ump")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Nullable
    private static Uri stripUmpParam(@Nullable Uri uri) {
        if (uri == null) {
            return null;
        }
        String raw = uri.toString();
        if (!raw.contains("ump=1")) {
            return null;
        }
        String cleaned = raw.replace("&ump=1", "").replace("?ump=1&", "?").replace("?ump=1", "");
        return cleaned.equals(raw) ? null : Uri.parse(cleaned);
    }

    private void closeQuietly() {
        try {
            mUpstream.close();
        } catch (IOException ignored) {
        }
    }

    @Nullable
    @Override
    public Uri getUri() {
        return mUpstream.getUri();
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return mUpstream.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        mChunkingActive = false;
        mCheckUmpErrorOnFirstRead = false;
        mOriginalSpec = null;
        mUpstream.close();
    }
}
