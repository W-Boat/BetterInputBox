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
    val morning=sky?.morning ?: sky?.evening
    val evening=sky?.evening ?: sky?.morning
    val dawn=when(morning) {
        "晴" -> Color(0xFFFF975F)
        "多云" -> Color(0xFFFFC396)
        "细雨" -> Color(0xFF9EC8D1)
        "大雨" -> Color(0xFF8897AC)
        "雾" -> Color(0xFFE5CDAC)
        "阴", "雪" -> Color(0xFFBBC7D9)
        else -> Color(0xFFFFAB70)
    }
    val left by animateColorAsState(dawn,tween(600),label="早晨")
    val right by animateColorAsState(if(evening=="晴") Color(0xFFFFCE45) else weatherColors[evening] ?: Color(0xFFFFDA61),tween(600),label="傍晚")
    val height by animateFloatAsState(if(reading) .16f else .54f+.12f*progress,tween(720),label="天际线")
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
