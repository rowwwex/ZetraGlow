package app.zetraglow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF080D0B)
private val Panel = Color(0xFF121B16)
private val Mint = Color(0xFF9BE7B5)
private val presets = listOf(Color(0xFFFFB45E),Color(0xFFFF5E78),Color(0xFFB58CFF),Color(0xFF6D9EFF),Color(0xFF62DCCB),Color(0xFFE9F0E8))

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ZetraGlowApp() }
    }
}

@Composable
private fun ZetraGlowApp() {
    var selected by remember { mutableStateOf(presets.first()) }
    var brightness by remember { mutableFloatStateOf(0.72f) }
    var powered by remember { mutableStateOf(false) }
    MaterialTheme(colorScheme = darkColorScheme(background=Bg,surface=Panel,primary=Mint,onBackground=Color(0xFFF0F5F1),onSurface=Color(0xFFF0F5F1))) {
        Surface(Modifier.fillMaxSize(), color=Bg) {
            Column(Modifier.fillMaxSize().padding(22.dp), verticalArrangement=Arrangement.spacedBy(22.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ZetraGlow",fontSize=29.sp,fontWeight=FontWeight.Bold)
                        Text("Свет под твоим контролем",color=Color(0xFF91A097),fontSize=13.sp)
                    }
                    Icon(Icons.Rounded.Bluetooth,contentDescription=null,tint=Mint)
                }
                Card(colors=CardDefaults.cardColors(containerColor=Panel),shape=RoundedCornerShape(26.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lightbulb,contentDescription=null,tint=Mint)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Моя лента",fontWeight=FontWeight.SemiBold)
                                Text("Демонстрационный режим · не подключено",color=Color(0xFF91A097),fontSize=12.sp)
                            }
                            Switch(checked=powered,onCheckedChange={powered=it})
                        }
                        Box(Modifier.fillMaxWidth().height(92.dp).background(if(powered) selected.copy(alpha=0.85f) else Color(0xFF27332C),RoundedCornerShape(18.dp)))
                        Text("Цвет",fontWeight=FontWeight.SemiBold)
                        LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            items(presets) { color ->
                                Surface(onClick={selected=color},modifier=Modifier.size(39.dp),shape=CircleShape,color=color,border=if(selected==color) BorderStroke(3.dp,Color.White) else null) {}
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("Яркость",fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                            Text((brightness*100).toInt().toString()+"%",color=Mint)
                        }
                        Slider(value=brightness,onValueChange={brightness=it})
                    }
                }
                Text("Эффекты",fontSize=18.sp,fontWeight=FontWeight.SemiBold)
                Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    listOf("Плавный","Пульс","Радуга").forEach {
                        Surface(color=Panel,shape=RoundedCornerShape(16.dp),modifier=Modifier.weight(1f)) {
                            Text(it,modifier=Modifier.padding(vertical=17.dp),textAlign=TextAlign.Center,fontSize=12.sp)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("Подключение появится после изучения BLE-протокола.",color=Color(0xFF718078),fontSize=11.sp)
            }
        }
    }
}
