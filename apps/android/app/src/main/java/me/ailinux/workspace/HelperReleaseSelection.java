package me.ailinux.workspace;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Offline selection only: selecting an asset never authorizes APK installation. */
final class HelperReleaseSelection {
    enum Channel { STABLE, SNAPSHOT }
    enum Distribution { GITHUB_SIDELOAD, MANAGED_STORE_OR_UNKNOWN }

    private static final String RELEASE_ASSETS = "https://github.com/derleiti/ailinux-helper/releases/download/";
    private static final Pattern TAG = Pattern.compile(
            "v([0-9]{1,5}\\.[0-9]{1,5}\\.[0-9]{1,5})(-test\\.[1-9][0-9]{0,4})?");
    private static final Pattern SHA256 = Pattern.compile("sha256:[a-f0-9]{64}");

    static final class Asset {
        final String name;
        final String browserDownloadUrl;
        final String state;
        final String digest;
        final long size;

        Asset(String name, String browserDownloadUrl, String state, String digest, long size) {
            this.name = name;
            this.browserDownloadUrl = browserDownloadUrl;
            this.state = state;
            this.digest = digest;
            this.size = size;
        }
    }

    private HelperReleaseSelection() { }

    /**
     * Caller has already classified the installation channel, and supplied the verified
     * per-edition build number for this release. Missing verification is not a candidate.
     * An updater must separately verify package ID, signer, installed/actual versionCode,
     * size and bytes of the APK before asking Android to install anything.
     */
    static Asset select(String installedPackage, Distribution distribution, Channel channel,
                        long installedVersionCode, long verifiedEditionVersionCode,
                        String tagName, Boolean draft, Boolean prerelease, List<Asset> assets) {
        HelperEdition.Edition edition = HelperEdition.edition(installedPackage);
        if (edition == null || distribution != Distribution.GITHUB_SIDELOAD || channel == null
                || installedVersionCode <= 0 || verifiedEditionVersionCode <= installedVersionCode
                || tagName == null || !Boolean.FALSE.equals(draft) || prerelease == null || assets == null) {
            return null;
        }
        Matcher tag = TAG.matcher(tagName);
        if (!tag.matches()) return null;
        boolean snapshotTag = tag.group(2) != null;
        if (snapshotTag != prerelease || snapshotTag != (channel == Channel.SNAPSHOT)) return null;

        String expectedName = edition.apkName(tag.group(1));
        Asset match = null;
        for (Asset asset : assets) {
            if (asset == null || !expectedName.equals(asset.name)) continue;
            if (match != null) return null;  // Ambiguous even if one duplicate is malformed.
            match = asset;
        }
        if (match == null || !"uploaded".equals(match.state) || match.size <= 0
                || match.digest == null || !SHA256.matcher(match.digest).matches()
                || !(RELEASE_ASSETS + tagName + "/" + expectedName).equals(match.browserDownloadUrl)) {
            return null;
        }
        return match;
    }
}
