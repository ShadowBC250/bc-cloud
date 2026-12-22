package com.drdisagree.teledrive.presentation.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val TeleDriveShapes = Shapes(
    // Fichário: square file-cabinet corners; the larger sizes keep a hint so sheets still read as cards.
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(0.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(4.dp)
)

/** Fichário buttons are square; Material buttons default to pills, so every call passes this. */
val AppButtonShape: Shape = RectangleShape

/** The same square corners for expressive buttons, which otherwise morph between pill shapes. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
val AppButtonShapes: ButtonShapes = ButtonShapes(shape = RectangleShape, pressedShape = RectangleShape)
