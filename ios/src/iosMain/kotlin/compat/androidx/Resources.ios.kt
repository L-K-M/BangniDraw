package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import ch.lkmc.bangnidraw.AppStrings
import ch.lkmc.bangnidraw.IosFiles
import java.io.File
import org.jetbrains.skia.Image

@Composable
fun stringResource(id: Int): String = AppStrings.get(id)

@Composable
fun stringResource(id: Int, vararg formatArgs: Any): String = AppStrings.get(id, *formatArgs)

@Composable
fun pluralStringResource(id: Int, count: Int): String = AppStrings.plural(id, count)

@Composable
fun pluralStringResource(id: Int, count: Int, vararg formatArgs: Any): String =
    AppStrings.plural(id, count, *formatArgs)

/** The one image the shared screens draw: the app icon in About. */
@Composable
fun painterResource(@Suppress("UNUSED_PARAMETER") id: Int): Painter = remember {
    val encoded = File(IosFiles.bundle, "ic_launcher_bg.png").readBytes()
    BitmapPainter(Image.makeFromEncoded(encoded).toComposeImageBitmap())
}
