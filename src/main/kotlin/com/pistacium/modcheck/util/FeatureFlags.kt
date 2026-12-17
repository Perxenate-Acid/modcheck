package com.pistacium.modcheck.util

object FeatureFlags {
    /**
     * Temporarily hides the Changelog / Check for updates menu items and skips
     * the automatic update check at startup. The update-check implementation is
     * kept intact so it can be enabled again by changing this flag.
     */
    const val UPDATE_FEATURES_ENABLED = false
}
