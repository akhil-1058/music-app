package com.openwave.player

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

data class Song(val uri: String, val title: String) {
    fun toMediaItem() = MediaItem.Builder().setMediaId(uri).setUri(uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build()).build()
}
private val ink = Color(0xFF101820)
private val panel = Color(0xFF1D2B36)
private val accent = Color(0xFF74E1CF)

class MainActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller by mutableStateOf<MediaController?>(null)
    private val prefs by lazy { getSharedPreferences("library", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync().also { future ->
            future.addListener({
                runCatching { future.get() }.onSuccess { controller = it }
            }, ContextCompat.getMainExecutor(this))
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary=accent, background=ink, surface=panel, onBackground=Color.White, onSurface=Color.White)) {
                PlayerScreen()
            }
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    private fun readSongs(key: String): List<Song> = runCatching {
        val a = JSONArray(prefs.getString(key, "[]") ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it).let { s -> Song(s.getString("uri"),s.getString("title")) } }
    }.getOrDefault(emptyList())
    private fun saveSongs(key: String, songs: List<Song>) {
        val a = JSONArray()
        songs.forEach { a.put(JSONObject().put("uri", it.uri).put("title", it.title)) }
        prefs.edit().putString(key,a.toString()).apply()
    }
    private fun titleOf(uri: Uri): String = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if (it.moveToFirst()) it.getString(0).substringBeforeLast(".") else null
    } ?: "Audio track"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PlayerScreen() {
        var library by remember { mutableStateOf(readSongs("songs")) }
        var queue by remember { mutableStateOf(readSongs("queue")) }
        var likes by remember { mutableStateOf(prefs.getStringSet("likes", emptySet())?.toSet() ?: emptySet()) }
        var tab by remember { mutableStateOf("Library") }
        var query by remember { mutableStateOf("") }
        var playing by remember { mutableStateOf(false) }
        var current by remember { mutableStateOf("") }
        var pos by remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var shuffle by remember { mutableStateOf(false) }
        var repeat by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
        var error by remember { mutableStateOf("") }
        val c = controller
        fun sync() {
            if (c == null) return
            playing = c.isPlaying
            current = c.currentMediaItem?.mediaId ?: ""
            pos = c.currentPosition.coerceAtLeast(0)
            duration = c.duration.coerceAtLeast(0)
            shuffle = c.shuffleModeEnabled
            repeat = c.repeatMode
            queue = (0 until c.mediaItemCount).map { i ->
                val item = c.getMediaItemAt(i)
                Song(item.mediaId, item.mediaMetadata.title?.toString() ?: "Track")
            }
            saveSongs("queue", queue)
            prefs.edit().putInt("index",c.currentMediaItemIndex).putLong("position",pos).apply()
        }
        DisposableEffect(c) {
            if (c != null && c.mediaItemCount == 0 && queue.isNotEmpty()) {
                val i = prefs.getInt("index",0).coerceIn(0,queue.lastIndex)
                c.setMediaItems(queue.map { it.toMediaItem() },i,prefs.getLong("position",0L))
                c.prepare()
            }
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { sync() }
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) { error = "Could not play this audio file. Check that it still exists." }
            }
            c?.addListener(listener)
            sync()
            onDispose { c?.removeListener(listener) }
        }
        LaunchedEffect(c) {
            var ticks = 0
            while (true) {
                if (c != null) {
                    pos=c.currentPosition.coerceAtLeast(0)
                    duration=c.duration.coerceAtLeast(0)
                    if (ticks++ % 10 == 0 && c.mediaItemCount > 0) prefs.edit().putInt("index", c.currentMediaItemIndex).putLong("position",pos).apply()
                }
                delay(500)
            }
        }
        val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            val added = uris.mapNotNull { uri ->
                runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    Song(uri.toString(), titleOf(uri))
                }.getOrNull()
            }
            library = (library + added).distinctBy { it.uri }
            saveSongs("songs",library)
            if (uris.isNotEmpty() && added.isEmpty()) error = "Unable to access the selected files."
        }
        fun play(song: Song) {
            c?.run {
                val idx = queue.indexOfFirst { it.uri == song.uri }
                if (idx >= 0) seekTo(idx,0) else { addMediaItem(song.toMediaItem()); seekTo(mediaItemCount-1,0) }
                prepare(); playWhenReady = true
            }
        }
        fun add(song: Song, next: Boolean) {
            c?.run {
                if (queue.any { it.uri==song.uri }) return@run
                if (next && mediaItemCount>0) addMediaItem((currentMediaItemIndex+1).coerceIn(0,mediaItemCount),song.toMediaItem()) else addMediaItem(song.toMediaItem())
                prepare()
            }
        }
        val active = queue.firstOrNull { it.uri==current }
        Scaffold(containerColor=ink,bottomBar={
            Column {
                if (active != null) {
                    Row(Modifier.fillMaxWidth().background(panel).clickable { tab="Player" }.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq,null,tint=accent)
                        Spacer(Modifier.width(12.dp))
                        Text(active.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        IconButton(onClick={ if (playing) c?.pause() else c?.play() }) { Icon(if(playing) Icons.Default.Pause else Icons.Default.PlayArrow,if(playing) "Pause" else "Play") }
                        IconButton(onClick={ c?.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext,"Next") }
                    }
                }
                NavigationBar(containerColor=ink) {
                    listOf("Library" to Icons.Default.LibraryMusic, "Search" to Icons.Default.Search,"Queue" to Icons.Default.QueueMusic,"Player" to Icons.Default.Headphones).forEach { (name,icon) ->
                        NavigationBarItem(selected=tab==name,onClick={tab=name},icon={Icon(icon,name)},label={Text(name)})
                    }
                }
            }
        }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(horizontal=20.dp, vertical=12.dp)) {
                Text("OPENWAVE",fontSize=13.sp,color=accent,fontWeight=FontWeight.Bold)
                Text(tab,fontSize=34.sp,fontWeight=FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                if(error.isNotEmpty()) { Text(error,color=MaterialTheme.colorScheme.error); TextButton(onClick={error=""}){Text("Dismiss")} }
                when(tab) {
                    "Library","Search" -> {
                        if(tab=="Search") OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Search your library")},singleLine=true)
                        else Button(onClick={import.launch(arrayOf("audio/*"))},Modifier.fillMaxWidth()) { Icon(Icons.Default.Add,null); Text("Import audio") }
                        Spacer(Modifier.height(12.dp))
                        Text(if(library.isEmpty()) "Add audio files from your device to begin. Your library stays on your phone." else "${library.size} tracks",color=Color(0xFFB2C1CB))
                        LazyColumn {
                            itemsIndexed(library.filter { query.isBlank() || tab!="Search" || it.title.contains(query,true) }) { _,song ->
                                Row(Modifier.fillMaxWidth().padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Icon(Icons.Default.MusicNote,null,tint=accent)
                                    Text(song.title,Modifier.weight(1f).clickable { play(song) }.padding(12.dp),maxLines=2)
                                    IconButton(onClick={
                                        likes=if(song.uri in likes) likes-song.uri else likes+song.uri
                                        prefs.edit().putStringSet("likes",likes).apply()
                                    }) { Icon(if(song.uri in likes) Icons.Default.Favorite else Icons.Default.FavoriteBorder,"Favourite") }
                                    var menu by remember { mutableStateOf(false) }
                                    Box {
                                        IconButton(onClick={menu=true}) { Icon(Icons.Default.MoreVert,"Track options") }
                                        DropdownMenu(menu,{menu=false}) {
                                            DropdownMenuItem(text={Text("Play next")},onClick={add(song,true);menu=false})
                                            DropdownMenuItem(text={Text("Add to queue")},onClick={add(song,false);menu=false})
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "Queue" -> {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text("${queue.size} tracks",Modifier.weight(1f))
                            TextButton(onClick={c?.clearMediaItems()}){Text("Clear")}
                        }
                        LazyColumn {
                            itemsIndexed(queue) { i,song ->
                                Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Text(song.title,Modifier.weight(1f).clickable { play(song) },color=if(current==song.uri) accent else Color.White,maxLines=2)
                                    IconButton(onClick={c?.moveMediaItem(i,i-1)},enabled=i>0){Icon(Icons.Default.KeyboardArrowUp,"Move up")}
                                    IconButton(onClick={c?.moveMediaItem(i,i+1)},enabled=i<queue.lastIndex){Icon(Icons.Default.KeyboardArrowDown,"Move down")}
                                    IconButton(onClick={c?.removeMediaItem(i)}){Icon(Icons.Default.Close,"Remove")}
                                }
                            }
                        }
                    }
                    else -> {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).background(panel,RoundedCornerShape(28.dp)),contentAlignment=Alignment.Center) {
                            Icon(Icons.Default.GraphicEq,null,Modifier.size(112.dp),tint=accent)
                        }
                        Spacer(Modifier.height(20.dp))
                        Text(active?.title ?: "Nothing playing",fontSize=24.sp,fontWeight=FontWeight.Bold,maxLines=2)
                        Slider(value=if(duration>0) (pos.toFloat()/duration).coerceIn(0f,1f) else 0f,onValueChange={if(duration>0)c?.seekTo((it*duration).toLong())},enabled=duration>0)
                        Text("${pos/60000}:${(pos/1000%60).toString().padStart(2,'0')} / ${duration/60000}:${(duration/1000%60).toString().padStart(2,'0')}")
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                            IconButton(onClick={c?.shuffleModeEnabled=!shuffle}){Icon(Icons.Default.Shuffle,"Shuffle",tint=if(shuffle)accent else Color.White)}
                            IconButton(onClick={c?.seekToPreviousMediaItem()}){Icon(Icons.Default.SkipPrevious,"Previous")}
                            FilledIconButton(onClick={if(playing)c?.pause() else c?.play()},enabled=active!=null,modifier=Modifier.size(60.dp)){Icon(if(playing)Icons.Default.Pause else Icons.Default.PlayArrow,if(playing)"Pause" else "Play")}
                            IconButton(onClick={c?.seekToNextMediaItem()}){Icon(Icons.Default.SkipNext,"Next")}
                            IconButton(onClick={c?.repeatMode=when(repeat){Player.REPEAT_MODE_OFF->Player.REPEAT_MODE_ALL;Player.REPEAT_MODE_ALL->Player.REPEAT_MODE_ONE;else->Player.REPEAT_MODE_OFF}}){Icon(if(repeat==Player.REPEAT_MODE_ONE)Icons.Default.RepeatOne else Icons.Default.Repeat,"Repeat",tint=if(repeat==Player.REPEAT_MODE_OFF)Color.White else accent)}
                        }
                    }
                }
            }
        }
    }
}
