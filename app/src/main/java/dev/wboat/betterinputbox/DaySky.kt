package dev.wboat.betterinputbox

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.random.Random

private fun grain(): ImageBitmap {
    val rng=Random(7103)
    val pixels=IntArray(192*192) {
        val v=rng.nextInt(256)
        android.graphics.Color.rgb(v,v,v)
    }
    return Bitmap.createBitmap(pixels,192,192,Bitmap.Config.ARGB_8888).asImageBitmap()
}

@Composable
fun DaySky(sky: Weather?, progress: Float, reading: Boolean) {
    val paper = MiuixTheme.colorScheme.surface
    val dark = isSystemInDarkTheme()
    val noise=remember { ShaderBrush(ImageShader(grain(),TileMode.Repeated,TileMode.Repeated)) }
    val left by animateColorAsState(weatherColors[sky?.morning] ?: Color(0xFFFFAC78),tween(600),label="早晨")
    val right by animateColorAsState(weatherColors[sky?.evening] ?: weatherColors[sky?.morning] ?: Color(0xFFFFD85D),tween(600),label="傍晚")
    val height by animateFloatAsState(if(reading) .16f else .42f+.14f*progress,tween(720),label="天际线")
    Canvas(Modifier.fillMaxSize()) {
        val weight=if(dark) .38f else .95f
        val x=size.width
        val y=size.height
        drawRect(Brush.linearGradient(listOf(lerp(paper,left,weight),lerp(paper,right,weight)),Offset(0f,y*.93f),Offset(x,y)))
        val top=1f-height
        drawRect(Brush.verticalGradient(0f to paper,top to paper,(top+height*.24f) to paper.copy(alpha=.92f),
            (top+height*.69f) to paper.copy(alpha=.39f),1f to paper.copy(alpha=.02f)))
        drawRect(noise,alpha=if(dark) .026f else .041f)
    }
}
