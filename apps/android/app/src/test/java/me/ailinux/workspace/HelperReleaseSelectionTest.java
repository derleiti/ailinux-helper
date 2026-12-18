package me.ailinux.workspace;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;
import static me.ailinux.workspace.HelperReleaseSelection.Channel.STABLE;
import static me.ailinux.workspace.HelperReleaseSelection.Channel.SNAPSHOT;
import static me.ailinux.workspace.HelperReleaseSelection.Distribution.GITHUB_SIDELOAD;
import static me.ailinux.workspace.HelperReleaseSelection.Distribution.MANAGED_STORE_OR_UNKNOWN;

public class HelperReleaseSelectionTest {
    private static final String PREFIX = "https://github.com/derleiti/ailinux-helper/releases/download/";
    private static final String PHONE = "me.ailinux.workspace";
    private static final String TV = "me.ailinux.workspace.tv";
    private static final String QUEST = "me.ailinux.workspace.quest";
    // Compact fixtures from the public GitHub release API. No live calls or APK downloads in tests.
    private static final String STABLE_TAG = "v2.91.3";
    private static final String SNAPSHOT_TAG = "v2.91.4-test.1";
    private static final List<HelperReleaseSelection.Asset> STABLE_ASSETS = fixtures(STABLE_TAG, List.of(
            uploaded("AILinux-Helper-2.91.3-android-quest.apk", "sha256:4f60433897e620dc311b51b8e411826a109f13cea665c31254cee5127404eea7", 6758739L),
            uploaded("AILinux-Helper-2.91.3-android-tv.apk", "sha256:be29d963ee3e801512f54ea69e152e3bd7141cc9b325502e0ccac1dc01eabd2f", 2477093L),
            uploaded("AILinux-Helper-2.91.3-android.apk", "sha256:11cd719da207a1cec05ab830400f78359f764778661d85ad0d07746bca3a10e3", 2473465L),
            uploaded("AILinux-Helper-2.91.3-linux-x86_64.AppImage", "sha256:39d57f2d77e4c9d59e7c5db3ac5159a346745d5ed8810fbd065a612fff510c2a", 125150082L),
            uploaded("release.json", "sha256:ab6e43e76f913d131ae2088a0717b5ff73142e24c5c3321117c4b5b5bbea911d", 6019L)));
    private static final List<HelperReleaseSelection.Asset> SNAPSHOT_ASSETS = fixtures(SNAPSHOT_TAG, List.of(
            uploaded("AILinux-Helper-2.91.4-android-quest.apk", "sha256:951f882526064c77a53dae09a95c9412f2c1374e3b545920fe594c3a5bc8427f", 6765332L),
            uploaded("AILinux-Helper-2.91.4-android-tv.apk", "sha256:25b8051b1e3088b847499c867b51672129ad7c291ac663b8c03f23650aca4af7", 2478929L),
            uploaded("AILinux-Helper-2.91.4-android.apk", "sha256:bd7ebac0d9768ec1ed4d9aceb97b75b2d700d53ff870406f11f17dbebc69ac78", 2475729L),
            uploaded("AILinux-Helper-2.91.4-linux-x86_64.AppImage", "sha256:821df2e91c5a621479a50ff6c5a9dae3265e02623ba74f6a128611ff343ae337", 125182866L),
            uploaded("snapshot-artifacts.json", "sha256:0edbf9e42fe65a965e59c195603d4caa99be6ecda7a4b3f1c98633c2ed127c54", 4383L)));

    private static HelperReleaseSelection.Asset uploaded(String name, String digest, long size) {
        return new HelperReleaseSelection.Asset(name, null, "uploaded", digest, size);
    }

    private static List<HelperReleaseSelection.Asset> fixtures(String tag, List<HelperReleaseSelection.Asset> assets) {
        java.util.ArrayList<HelperReleaseSelection.Asset> withLinks = new java.util.ArrayList<>();
        for (HelperReleaseSelection.Asset asset : assets) {
            withLinks.add(new HelperReleaseSelection.Asset(asset.name, PREFIX + tag + "/" + asset.name,
                    asset.state, asset.digest, asset.size));
        }
        return withLinks;
    }

    private static HelperReleaseSelection.Asset stable(String edition, long installed, long candidate,
                                                       List<HelperReleaseSelection.Asset> assets) {
        return HelperReleaseSelection.select(edition, GITHUB_SIDELOAD, STABLE, installed, candidate,
                STABLE_TAG, false, false, assets);
    }

    @Test public void stableUsesExactAssetForEachApplicationId() {
        assertEquals("AILinux-Helper-2.91.3-android.apk", stable(PHONE,59,60,STABLE_ASSETS).name);
        assertEquals("AILinux-Helper-2.91.3-android-tv.apk", stable(TV,59,60,STABLE_ASSETS).name);
        assertEquals("AILinux-Helper-2.91.3-android-quest.apk", stable(QUEST,59,60,STABLE_ASSETS).name);
    }

    @Test public void optedInSnapshotUsesBaseVersionInAssetNameForEachEdition() {
        String[] ids = {PHONE, TV, QUEST};
        String[] names = {"android", "android-tv", "android-quest"};
        for (int i=0; i<ids.length; i++) {
            HelperReleaseSelection.Asset asset = HelperReleaseSelection.select(ids[i], GITHUB_SIDELOAD,
                    SNAPSHOT, 60, 61, SNAPSHOT_TAG, false, true, SNAPSHOT_ASSETS);
            assertEquals("AILinux-Helper-2.91.4-" + names[i] + ".apk", asset.name);
        }
    }

    @Test public void noImplicitSnapshotOrChannelFallback() {
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,STABLE,60,61,SNAPSHOT_TAG,false,true,SNAPSHOT_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,SNAPSHOT,59,60,STABLE_TAG,false,false,STABLE_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,null,59,60,STABLE_TAG,false,false,STABLE_ASSETS));
    }

    @Test public void draftsMissingFlagsAndMislabeledTagsFailClosed() {
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,STABLE,59,60,STABLE_TAG,true,false,STABLE_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,STABLE,59,60,STABLE_TAG,null,false,STABLE_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,STABLE,59,60,STABLE_TAG,false,null,STABLE_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,SNAPSHOT,60,61,SNAPSHOT_TAG,false,false,SNAPSHOT_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,GITHUB_SIDELOAD,STABLE,59,60,"v2.91.3-rc1",false,false,STABLE_ASSETS));
    }

    @Test public void versionCodeMustBeKnownAndStrictlyNewer() {
        assertNull(stable(PHONE,60,60,STABLE_ASSETS));
        assertNull(stable(PHONE,61,60,STABLE_ASSETS));
        assertNull(stable(PHONE,59,0,STABLE_ASSETS));
        assertNull(stable(PHONE,0,60,STABLE_ASSETS));
    }

    @Test public void storeUnknownAndLookalikePackagesCannotUseGitHub() {
        assertNull(HelperReleaseSelection.select(PHONE,MANAGED_STORE_OR_UNKNOWN,STABLE,59,60,STABLE_TAG,false,false,STABLE_ASSETS));
        assertNull(HelperReleaseSelection.select(PHONE,null,STABLE,59,60,STABLE_TAG,false,false,STABLE_ASSETS));
        assertNull(stable("different.vendor.tv",59,60,STABLE_ASSETS));
        assertNull(stable("me.ailinux.workspace.quest.beta",59,60,STABLE_ASSETS));
    }

    @Test public void missingWrongOrAmbiguousEditionFailsClosed() {
        HelperReleaseSelection.Asset quest = stable(QUEST,59,60,STABLE_ASSETS);
        HelperReleaseSelection.Asset phone = stable(PHONE,59,60,STABLE_ASSETS);
        assertNull(stable(TV,59,60,List.of()));
        assertNull(stable(PHONE,59,60,List.of(quest)));
        assertNull(stable(PHONE,59,60,List.of(phone,phone)));
        assertNull(stable(PHONE,59,60,List.of(phone,uploaded(phone.name,null,0))));
    }

    @Test public void noMissingDigestUnpublishedAssetOrForeignUrl() {
        HelperReleaseSelection.Asset phone = stable(PHONE,59,60,STABLE_ASSETS);
        assertNull(stable(PHONE,59,60,List.of(new HelperReleaseSelection.Asset(
                phone.name, phone.browserDownloadUrl, "new", phone.digest, phone.size))));
        assertNull(stable(PHONE,59,60,List.of(new HelperReleaseSelection.Asset(
                phone.name, phone.browserDownloadUrl, "uploaded", null, phone.size))));
        assertNull(stable(PHONE,59,60,List.of(new HelperReleaseSelection.Asset(
                phone.name, phone.browserDownloadUrl, "uploaded", phone.digest, 0))));
        assertNull(stable(PHONE,59,60,List.of(new HelperReleaseSelection.Asset(
                phone.name, "https://github.com/other/project/releases/download/v2.91.3/" + phone.name,
                "uploaded", phone.digest, phone.size))));
    }
}
