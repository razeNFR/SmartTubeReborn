package com.liskovsoft.mediaserviceinterfaces.data;

public interface DislikeData {
    String getVideoId();
    String getLikeCount();
    String getDislikeCount();
    long getViewCount();
    /**
     * Share of likes among the votes, -1 if unknown
     */
    int getLikePercent();
}
