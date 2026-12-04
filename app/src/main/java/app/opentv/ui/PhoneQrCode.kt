/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opentv.pairing.QrCodes
import app.opentv.ui.design.SetteeShapes

/** A QR code for [url], dark on white so a phone can read it off the TV, [size] square. */
@Composable
fun PhoneQrCode(url: String, description: String, size: Dp = QR_SIZE) {
    // Drawn once per address: encoding isn't free, and the content doesn't change.
    val qr = remember(url) { QrCodes.render(url, QR_SIZE_PX) } ?: return
    Image(
        qr.asImageBitmap(),
        contentDescription = description,
        modifier = Modifier
            .size(size)
            .background(Color.White, SetteeShapes.Card)
            .padding(QR_PADDING),
    )
}

private const val QR_SIZE_PX = 600
private val QR_SIZE = 200.dp
private val QR_PADDING = 10.dp
