package io.github.gdshome.tavernmobile

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as listItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Palette = darkColorScheme(
    primary=Color(0xFFE4B4F2), onPrimary=Color(0xFF331B40),
    secondary=Color(0xFFF0BAA9), onSecondary=Color(0xFF44261F),
    background=Color(0xFF15141C), onBackground=Color(0xFFF5F1F8),
    surface=Color(0xFF1F1E2A), onSurface=Color(0xFFF5F1F8),
    surfaceVariant=Color(0xFF302E3D),onSurfaceVariant=Color(0xFFC1BCCF),
    outline=Color(0xFF655F75), error=Color(0xFFFFB4AB)
)
@Composable
internal fun TavernTheme(content:@Composable ()->Unit) = MaterialTheme(colorScheme=Palette,content=content)

@Composable
internal fun Notice(message:String,busy:Boolean) {
    Surface(color=MaterialTheme.colorScheme.surfaceVariant, shape=RoundedCornerShape(12.dp),
        modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp)) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            if(busy) CircularProgressIndicator(modifier=Modifier.size(16.dp),strokeWidth=2.dp)
            Text(message,style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun CharacterLibrary(
    cards:List<CharacterCard>,grid:Boolean,busy:Boolean,notice:String,server:String,revision:Int,
    onGrid:(Boolean)->Unit,onRefresh:()->Unit,onSettings:()->Unit,onWeb:()->Unit,onOpen:(CharacterCard)->Unit,
    loadThumbnail:suspend (CharacterCard,Int)->Bitmap?
) {
    var query by rememberSaveable { mutableStateOf("") }
    var favourites by rememberSaveable { mutableStateOf(false) }
    val visible=remember(cards,query,favourites) {
        cards.filter { (query.isBlank()||it.name.contains(query.trim(),ignoreCase=true)) && (!favourites||it.favourite) }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(start=18.dp,end=10.dp,top=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text("Tavern Mobile",style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary,modifier=Modifier.weight(1f))
            TextButton(enabled=!busy,onClick=onRefresh){ Text("Refresh") }
            TextButton(enabled=!busy,onClick=onSettings){ Text("Settings") }
        }
        Column(Modifier.padding(horizontal=18.dp)) {
            Text("Characters",fontSize=34.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
            Text("${cards.size} characters · ${server.removePrefix("https://").removePrefix("http://").trimEnd('/')}",
                color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value=query,onValueChange={query=it},modifier=Modifier.fillMaxWidth(),
                singleLine=true,label={Text("Search characters")},shape=RoundedCornerShape(15.dp),
                trailingIcon={if(query.isNotEmpty())TextButton(onClick={query=""}){Text("Clear")}}
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=!favourites,onClick={favourites=false},label={Text("All")})
                FilterChip(selected=favourites,onClick={favourites=true},label={Text("Favourites")})
                Spacer(Modifier.weight(1f))
                TextButton(onClick={onGrid(!grid)}){Text(if(grid)"List view" else "Grid view")}
            }
        }
        if(notice.isNotBlank()) Notice(notice,busy)
        if(visible.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp),contentAlignment=Alignment.Center) {
                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(if(cards.isEmpty())"No characters found" else "No matching characters",style=MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(if(cards.isEmpty())"Import a character in SillyTavern, then refresh." else "Try a different search or filter.",
                        color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
                    if(cards.isEmpty()) TextButton(enabled=!busy,onClick=onWeb){Text("Open SillyTavern")}
                    else TextButton(onClick={query="";favourites=false}){Text("Clear filters")}
                }
            }
        } else if(grid) {
            LazyVerticalGrid(
                columns=GridCells.Adaptive(minSize=146.dp),modifier=Modifier.weight(1f).fillMaxWidth(),
                contentPadding=PaddingValues(horizontal=18.dp,vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(14.dp)
            ) {
                gridItems(visible,key={it.avatar}) { card ->
                    PortraitCard(card,busy,revision,loadThumbnail,onOpen)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(horizontal=18.dp,vertical=8.dp),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                listItems(visible,key={it.avatar}){card->CompactCard(card,busy,revision,loadThumbnail,onOpen)}
            }
        }
        HorizontalDivider(color=MaterialTheme.colorScheme.surfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=6.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Text("${visible.size} shown",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
            TextButton(enabled=!busy,onClick=onWeb){ Text("Open SillyTavern") }
        }
    }
}

@Composable
private fun PortraitCard(card:CharacterCard,busy:Boolean,revision:Int,load:suspend (CharacterCard,Int)->Bitmap?,open:(CharacterCard)->Unit) {
    Card(onClick={open(card)},enabled=!busy,
        shape=RoundedCornerShape(17.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)) {
        Box {
            Avatar(card,revision,load,Modifier.fillMaxWidth().aspectRatio(.84f))
            if(card.favourite) Surface(color=Color(0xE61F1E2A),shape=RoundedCornerShape(14.dp),modifier=Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Text("★",color=MaterialTheme.colorScheme.secondary,modifier=Modifier.padding(horizontal=9.dp,vertical=5.dp),fontSize=15.sp)
            }
        }
        Column(Modifier.padding(horizontal=12.dp,vertical=11.dp)) {
            Text(card.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text("Open chat",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun CompactCard(card:CharacterCard,busy:Boolean,revision:Int,load:suspend (CharacterCard,Int)->Bitmap?,open:(CharacterCard)->Unit) {
    Card(onClick={open(card)},enabled=!busy,shape=RoundedCornerShape(15.dp),
        colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)) {
        Row(Modifier.fillMaxWidth().padding(9.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Avatar(card,revision,load,Modifier.size(width=74.dp,height=88.dp).clip(RoundedCornerShape(11.dp)))
            Column(Modifier.weight(1f)) {
                Text(card.name,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text("Open chat",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.primary)
            }
            if(card.favourite)Text("★",color=MaterialTheme.colorScheme.secondary)
            Text("›",fontSize=28.sp,color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.padding(end=8.dp))
        }
    }
}

@Composable
private fun Avatar(card:CharacterCard,revision:Int,load:suspend(CharacterCard,Int)->Bitmap?,modifier:Modifier) {
    var image by remember(card.avatar,revision){mutableStateOf<Bitmap?>(null)}
    var loading by remember(card.avatar,revision){mutableStateOf(true)}
    LaunchedEffect(card.avatar,revision) {
        image=load(card,revision)
        loading=false
    }
    Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF383148),Color(0xFF5C3F65),Color(0xFF302A3C)))),contentAlignment=Alignment.Center) {
        val bitmap=image
        if(bitmap!=null) Image(bitmap.asImageBitmap(),contentDescription=null,contentScale=ContentScale.Crop,modifier=Modifier.fillMaxSize())
        else Column(horizontalAlignment=Alignment.CenterHorizontally) {
            Text(card.name.trim().split(Regex("\\s+")).take(2).mapNotNull{it.firstOrNull()}.joinToString("").uppercase().ifBlank{"?"},
                style=MaterialTheme.typography.headlineMedium,color=Color(0xFFEADBF0),fontWeight=FontWeight.SemiBold)
            if(loading){Spacer(Modifier.height(8.dp));CircularProgressIndicator(modifier=Modifier.size(14.dp),strokeWidth=2.dp,color=Color(0xFFEADBF0))}
        }
    }
}

@Composable
internal fun ServerSetup(initial:String,message:String,canReturn:Boolean,onConnect:(String)->Unit,onCancel:()->Unit) {
    var url by rememberSaveable(initial){mutableStateOf(initial)}
    var consent by rememberSaveable(initial){mutableStateOf(false)}
    val cleartext=url.trim().startsWith("http://",ignoreCase=true)
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(24.dp))
            Text("Connect to SillyTavern",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
            Text("Enter the same address you use in your phone’s browser. Your existing account, characters and chats stay on your server.",
                color=MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(value=url,onValueChange={url=it;consent=false},label={Text("Server address")},
                placeholder={Text("http://192.168.1.10:8000")},singleLine=true,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),modifier=Modifier.fillMaxWidth())
            if(cleartext) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(checked=consent,onCheckedChange={consent=it})
                    Text("I understand HTTP is unencrypted. Use only on a trusted LAN or VPN.",style=MaterialTheme.typography.bodySmall)
                }
            }
            if(message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.secondary,style=MaterialTheme.typography.bodySmall)
            Button(onClick={onConnect(url)},enabled=url.isNotBlank()&&(!cleartext||consent),modifier=Modifier.fillMaxWidth().height(52.dp)) {Text("Connect")}
            if(canReturn) OutlinedButton(onClick=onCancel,modifier=Modifier.fillMaxWidth()){Text("Back")}
            Text("HTTPS is recommended for remote access. Login is handled by SillyTavern in the embedded browser.",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)
        }
    }
}

@Preview(showBackground=true,widthDp=390,heightDp=844,backgroundColor=0xFF15141C)
@Composable
private fun ExampleLibrary() {
    TavernTheme {
        CharacterLibrary(listOf(
            CharacterCard("aiko.png","Aiko Fujimoto",true,true),
            CharacterCard("reina.png","Reina Kurose",true,true),
            CharacterCard("yuna.png","Yuna Tachibana",false,true),
            CharacterCard("example.png","Example character",false,false)
        ),true,false,"","http://192.168.1.10:8000",0,{},{},{},{},{},{_,_->null})
    }
}
