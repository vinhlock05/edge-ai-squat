package vn.edu.se405.edgeaisquat.pose

/** Map normalized analysis-image coordinates into a centered, fit-scaled view. */
internal fun mapPosePoint(
    x: Float,
    y: Float,
    imageWidth: Int,
    imageHeight: Int,
    viewWidth: Float,
    viewHeight: Float,
): Pair<Float, Float>? {
    require(imageWidth > 0 && imageHeight > 0 && viewWidth > 0 && viewHeight > 0)
    if (!x.isFinite() || !y.isFinite() || x !in 0f..1f || y !in 0f..1f) return null
    val scale = minOf(viewWidth / imageWidth, viewHeight / imageHeight)
    val displayedWidth = imageWidth * scale
    val displayedHeight = imageHeight * scale
    return (viewWidth - displayedWidth) / 2f + x * displayedWidth to
        (viewHeight - displayedHeight) / 2f + y * displayedHeight
}

/** Undo the clockwise pixel rotation applied by CameraAdapter, in continuous pixel coordinates. */
internal fun orientedToBufferPoint(
    x: Float, y: Float, orientedWidth: Int, orientedHeight: Int, rotation: Int,
): Pair<Float, Float>? {
    require(orientedWidth > 0 && orientedHeight > 0)
    require(rotation in setOf(0, 90, 180, 270))
    if (!x.isFinite() || !y.isFinite() || x !in 0f..1f || y !in 0f..1f) return null
    val px = x * orientedWidth
    val py = y * orientedHeight
    return when (rotation) {
        0 -> px to py
        90 -> py to (orientedWidth - px)
        180 -> (orientedWidth - px) to (orientedHeight - py)
        else -> (orientedHeight - py) to px
    }
}
