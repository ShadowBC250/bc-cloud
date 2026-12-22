package com.drdisagree.teledrive.presentation.shell

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The BC Cloud mark: a red cartridge with a cloud on its label. Same drawing as the app icon. */
val BcCloudMark: ImageVector = ImageVector.Builder("BcCloud", 64.dp, 64.dp, 64f, 64f).apply {
    addPath(addPathNodes("M6 4h52v44h-6v12H12V48H6z"), fill = SolidColor(Color(0xFFC8102E)))
    addPath(
        addPathNodes("M20 40a9 9 0 0 1-1-17.9A13 13 0 0 1 44 20a10 10 0 0 1 0 20z"),
        fill = SolidColor(Color.White)
    )
    addPath(
        addPathNodes("M20 52h5v8h-5zM29.5 52h5v8h-5zM39 52h5v8h-5z"),
        fill = SolidColor(Color.White)
    )
}.build()

@Composable
fun BcCloudLogo(modifier: Modifier = Modifier) {
    Image(imageVector = BcCloudMark, contentDescription = null, modifier = modifier)
}
