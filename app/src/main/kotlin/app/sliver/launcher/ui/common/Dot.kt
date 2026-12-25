package app.sliver.launcher.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A tiny filled dot. [description] is for surfaces whose label is not already in the same semantics node. */
@Composable
fun Dot(
    color: Color,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val withSemantics = if (description != null) {
        Modifier.semantics { contentDescription = description }
    } else {
        Modifier
    }
    Canvas(modifier.size(6.dp).then(withSemantics)) {
        drawCircle(color)
    }
}
