package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import com.luxxcas.tickhub.R
import top.yukonga.miuix.kmp.basic.Icon

/**
 * Local vector icons (zero third-party dependency). Kept for the swipe-delete
 * affordance; the bottom tabs themselves use Miuix NavigationBar icons.
 */
@Composable
fun DeleteLineIcon(tint: Color, modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_delete_outlined),
        contentDescription = t("删除"),
        tint = tint,
        modifier = modifier,
    )
}
