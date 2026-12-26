package app.flatline

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

internal val sunset = Color(0xFFFF639F)
internal val laser = Color(0xFF58F6EC)
internal val violet = Color(0xFFBC99FF)
internal var themeMode by mutableStateOf("Neon")
internal var spanish by mutableStateOf(false)
internal fun tr(en: String, es: String) = if (spanish) es else en
internal val Bg get() = if (themeMode == "AMOLED") Color.Black else Color(0xFF090A1B)
internal val Card get() = if (themeMode == "AMOLED") Color(0xFF080810) else Color(0xFF171833)
internal val Line = Color(0xFF444364)
internal val Ink = Color(0xFFF7F5FF)
internal val Dim = Color(0xFFC2BFDF)
internal val Amber = Color(0xFFFFC46A)
internal val Series = laser
internal val Good = Color(0xFF70F3B0)

@Composable internal fun palette(): ColorScheme {
    if (themeMode == "Dynamic" && Build.VERSION.SDK_INT >= 31) return dynamicDarkColorScheme(LocalContext.current)
    return darkColorScheme(primary = laser, onPrimary = Color(0xFF062326), secondary = sunset, tertiary = Amber,
        background = Bg, surface = Bg, onSurface = Ink, surfaceContainerHigh = Card, outline = Line,
        secondaryContainer = Color(0xFF493574), onSecondaryContainer = Ink, onSurfaceVariant = Dim)
}

@Composable internal fun Horizon() {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(
        listOf(Color(0xFF201849), Color(0xFF50247D), Color(0xFF161333))))) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val horizon = h * .69f
            val sun = Offset(w * .808f, h * .46f)
            val radius = min(w * .155f, h * .33f)
            drawCircle(Brush.radialGradient(listOf(sunset.copy(.65f), Color.Transparent), sun, radius * 2.2f), radius * 2.2f, sun)
            for (i in 1..57) drawCircle(Ink.copy(.56f), if (i%7==0) 2.1f else 1f, Offset(w*((i*73)%101)/101f, horizon*((i*43)%79)/79f))
            val fill = Brush.verticalGradient(listOf(Color(0xFFFFDB67), sunset, Color(0xFFFF21AC)), sun.y-radius, sun.y+radius)
            drawCircle(fill, radius, sun)
            repeat(7) { i ->
                val y = sun.y + radius * (i*.13f-.05f)
                val dx = sqrt(max(0f, radius*radius-(y-sun.y)*(y-sun.y)))
                drawLine(Color(0xFF532277), Offset(sun.x-dx,y),Offset(sun.x+dx,y),radius*(.018f+.009f*i))
            }
            repeat(2) { n ->
                val path = Path()
                path.moveTo(0f,horizon)
                for (i in 0..44) path.lineTo(w*i/44, horizon-h*(.05f+abs(sin(i*1.9f+n*3f))*.11f+sin(i*.45f)*.055f)*(1-n*.44f))
                path.lineTo(w,horizon); path.close()
                drawPath(path, if(n==0) Color(0xFF642880) else Bg)
            }
            drawRect(Color(0xFF100E2B), Offset(0f,horizon))
            for (k in -13..13) drawLine(violet.copy(.48f), Offset(w*.75f+k*w*.019f,horizon),Offset(w*.75f+k*w*.17f,h),1.5f)
            repeat(7) { k ->
                val y = horizon + (h-horizon)*k*k/36
                drawLine(if(k==0) laser else violet.copy(.6f),Offset(0f,y),Offset(w,y),1.7f)
            }
            drawRect(Brush.horizontalGradient(listOf(Color(0xEE110F31),Color.Transparent),endX=w*.78f))
        }
        Column(Modifier.padding(19.dp)) {
            Text("F L   /   " + BuildConfig.VERSION_NAME, color=laser, fontFamily=FontFamily.Monospace, fontSize=12.sp)
            Text("Flatline", fontSize=38.sp, fontWeight=FontWeight.Black, color=Ink, letterSpacing=(-1).sp)
            Spacer(Modifier.height(18.dp))
            Text(tr("PERFORMANCE LAB","LABORATORIO"), fontSize=11.sp, letterSpacing=2.sp, color=Amber, fontFamily=FontFamily.Monospace)
        }
    }
}

@Composable internal fun Appearance(store: Store) {
    Heading(tr("Appearance","Aspecto"))
    FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOfNotNull("Neon","AMOLED",if(Build.VERSION.SDK_INT>=31) "Dynamic" else null).forEach { name ->
            FilterChip(themeMode==name, { themeMode=name; store.prefs.edit().putString("theme",name).apply() }, {Text(name)})
        }
    }
    Toggle("Español · navegación / controls",spanish) { spanish=it; store.prefs.edit().putBoolean("spanish",it).apply() }
}
