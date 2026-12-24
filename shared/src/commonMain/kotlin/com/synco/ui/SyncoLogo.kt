package com.synco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

private const val SYNCO_VIEW_BOX_SIZE = 490f

private const val SYNCO_PETAL_PATH =
    "M0.1 -232.1C9.1 -228 14.4 -217.5 15.7 -207.8C16.8 -200 14.5 -192.7 6.9 -189.3" +
        "C4.6 -188.2 2.4 -188.1 -0.1 -187.9C-2.6 -188.2 -4.7 -188.3 -7.1 -189.3" +
        "C-14.7 -192.9 -16.8 -200.2 -15.7 -208C-14.3 -217.6 -9.1 -228.3 0.1 -232.1Z" +
        "M48.6 -205.7C56.1 -204.6 63.9 -197.4 57.4 -189.8C53.8 -185.4 46.2 -183.8 41.3 -181.1" +
        "C29.1 -174.3 16.8 -163.9 13.6 -149.6C10.9 -137.5 15.7 -124.5 18.6 -112.7" +
        "C22.7 -96.2 24.8 -79.4 16.8 -63.6C13.1 -56.2 8.1 -48.1 -0.2 -45.8" +
        "C-7.9 -48.3 -12.5 -55.5 -16.2 -62.5C-24.7 -78.4 -22.9 -95.4 -18.7 -112.3" +
        "C-15.6 -124.7 -10.3 -138.7 -14.1 -151.5C-18 -165 -29.8 -174.8 -41.6 -181.3" +
        "C-47.6 -184.6 -59.1 -186.7 -59.6 -195.1C-60.2 -204.5 -50 -206.9 -42.8 -204.7" +
        "C-34.5 -202.1 -27.2 -196 -21.1 -190C-15.7 -184.7 -10.9 -178.9 -3 -177.7" +
        "C8.4 -175.9 15.1 -184.4 22.5 -191.4C30 -198.4 38.4 -204.3 48.6 -205.7Z" +
        "M63.5 -177.6C63.5 -176.2 64 -175.3 63.5 -173.8C62.1 -169.8 55.9 -166.9 52.7 -164.4" +
        "C45.3 -158.7 38.4 -152.4 32.1 -145.5C28 -141.1 24.4 -135.2 19.6 -132.1" +
        "C12 -149.7 26.3 -166.1 40.8 -174.8C44.8 -177.2 49.3 -179.6 53.9 -180.6" +
        "C56.2 -181.1 58.8 -181.7 60.9 -180.5C62.3 -179.7 62.5 -178.6 63.5 -177.6Z" +
        "M0 -109.9C-0.2 -109.6 -0.6 -109.5 -0.8 -109.2C-2.5 -106.7 -2.7 -102.2 -3.2 -99.3" +
        "C-4.4 -92.2 -4.8 -84.9 -3.4 -77.8C-3 -75.7 -2.6 -72.8 -1.4 -71" +
        "C-1 -70.4 -0.3 -70.2 0 -69.8C0.3 -70.2 1 -70.4 1.4 -71" +
        "C2.6 -72.8 3 -75.7 3.4 -77.8C4.8 -84.9 4.4 -92.2 3.2 -99.3" +
        "C2.7 -102.2 2.5 -106.7 0.8 -109.2C0.6 -109.5 0.2 -109.6 0 -109.9Z" +
        "M-63.5 -177.6C-62.5 -178.6 -62.3 -179.7 -60.9 -180.5C-58.8 -181.7 -56.2 -181.1 -53.9 -180.6" +
        "C-49.3 -179.6 -44.8 -177.2 -40.8 -174.8C-26.3 -166.1 -12 -149.7 -19.6 -132.1" +
        "C-24.4 -135.2 -28 -141.1 -32.1 -145.5C-38.4 -152.4 -45.3 -158.7 -52.7 -164.4" +
        "C-55.9 -166.9 -62.1 -169.8 -63.5 -173.8C-64 -175.3 -63.5 -176.2 -63.5 -177.6Z"

@Composable
fun SyncoLogo(
    modifier: Modifier = Modifier,
    tint: Color = SyncoPalette.Ink,
) {
    val petalPath = remember {
        PathParser()
            .parsePathString(SYNCO_PETAL_PATH)
            .toPath()
            .apply { fillType = PathFillType.EvenOdd }
    }

    Canvas(modifier = modifier) {
        val factor = minOf(size.width, size.height) / SYNCO_VIEW_BOX_SIZE
        translate(left = size.width / 2f, top = size.height / 2f) {
            scale(scaleX = factor, scaleY = factor, pivot = Offset.Zero) {
                for (i in 0 until 8) {
                    rotate(degrees = i * 45f, pivot = Offset.Zero) {
                        drawPath(path = petalPath, color = tint)
                    }
                }
            }
        }
    }
}
