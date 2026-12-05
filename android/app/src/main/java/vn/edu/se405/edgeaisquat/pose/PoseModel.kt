package vn.edu.se405.edgeaisquat.pose

import android.content.res.AssetManager

/**
 * MediaPipe Pose Landmarker bundles the app can run, with the SHA256 pinned for each.
 * Bundles are not in Git; Lite is optional (shown only when the asset exists).
 * Lite's hash is pinned from the team's download (29/11/2026), not a published checksum.
 */
enum class PoseModel(val label: String, val assetName: String, val sha256: String) {
    FULL("Full", "pose_landmarker_full.task", "4eaa5eb7a98365221087693fcc286334cf0858e2eb6e15b506aa4a7ecdcec4ad"),
    LITE("Lite", "pose_landmarker_lite.task", "59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a");

    companion object {
        /** Models whose asset is packaged in this build; Full first. */
        fun available(assets: AssetManager): List<PoseModel> {
            val names = runCatching { assets.list("")?.toSet().orEmpty() }.getOrDefault(emptySet())
            return entries.filter { it.assetName in names }
        }
    }
}
