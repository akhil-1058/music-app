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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import androidx.media3.common.MimeTypes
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

data class Song(
    val uri: String, val title: String, val artist: String = "",
    val artwork: String = "", val sourcePage: String = ""
) {
    val online get() = uri.startsWith("https://api.audius.co/v1/tracks/")
    fun toMediaItem() = MediaItem.Builder().setMediaId(uri).setUri(uri)
        .apply { if (online) setMimeType(MimeTypes.AUDIO_MPEG) }
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(artist)
            .setArtworkUri(artwork.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
            .setExtras(Bundle().apply { putString("sourcePage",sourcePage) }).build()).build()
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
        (0 until a.length()).map { a.getJSONObject(it).let { s -> Song(s.getString("uri"),s.getString("title"),s.optString("artist"),s.optString("artwork"),s.optString("sourcePage")) } }
    }.getOrDefault(emptyList())
    private fun saveSongs(key: String, songs: List<Song>) {
        val a = JSONArray()
        songs.forEach { a.put(JSONObject().put("uri", it.uri).put("title", it.title).put("artist",it.artist).put("artwork",it.artwork).put("sourcePage",it.sourcePage)) }
        prefs.edit().putString(key,a.toString()).apply()
    }
    private fun titleOf(uri: Uri): String = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if (it.moveToFirst()) it.getString(0).substringBeforeLast(".") else null
    } ?: "Audio track"

    private fun openPage(url: String) {
        if (url.startsWith("https://audius.co/") || url == "https://audius.co" || url.startsWith("https://redirect.audius.co/"))
            runCatching { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
    }

    @Composable
    private fun TrackArtwork(song: Song?, modifier: Modifier = Modifier) {
        Box(modifier.clip(RoundedCornerShape(14.dp)).background(panel),contentAlignment=Alignment.Center) {
            Icon(Icons.Default.GraphicEq,null,tint=accent)
            if (song?.artwork?.startsWith("https://")==true)
                AsyncImage(model=song.artwork,contentDescription=null,modifier=Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        }
    }

    @Composable
    private fun TrackRow(song: Song, liked: Boolean, onPlay: ()->Unit, onLike: ()->Unit, onNext: ()->Unit, onAdd: ()->Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
            TrackArtwork(song,Modifier.size(48.dp))
            Column(Modifier.weight(1f).clickable(onClick=onPlay).padding(horizontal=12.dp,vertical=8.dp)) {
                Text(song.title,maxLines=2,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.Medium)
                Text(if(song.online) listOf(song.artist,"Audius").filter{it.isNotBlank()}.joinToString(" · ") else "On device",color=Color(0xFFB2C1CB),fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            IconButton(onClick=onLike) { Icon(if(liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,"Favourite") }
            var menu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick={menu=true}){Icon(Icons.Default.MoreVert,"Track options")}
                DropdownMenu(menu,{menu=false}) {
                    DropdownMenuItem(text={Text("Play")},onClick={onPlay();menu=false})
                    DropdownMenuItem(text={Text("Play next")},onClick={onNext();menu=false})
                    DropdownMenuItem(text={Text("Add to queue")},onClick={onAdd();menu=false})
                    if(song.online) DropdownMenuItem(text={Text("Open on Audius")},onClick={openPage(song.sourcePage);menu=false})
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun PlayerScreen() {
        var library by remember { mutableStateOf(readSongs("songs")) }
        var queue by remember { mutableStateOf(readSongs("queue")) }
        var likes by remember { mutableStateOf(prefs.getStringSet("likes", emptySet())?.toSet() ?: emptySet()) }
        var tab by remember { mutableStateOf("Home") }
        var onlineEnabled by remember { mutableStateOf(prefs.getBoolean("onlineEnabled",false)) }
        var onlineSearch by remember { mutableStateOf(true) }
        val provider = remember { AudiusCatalog() }
        var trending by remember { mutableStateOf(emptyList<Song>()) }
        var results by remember { mutableStateOf(emptyList<Song>()) }
        var catalogueLoading by remember { mutableStateOf(false) }
        var catalogueError by remember { mutableStateOf("") }
        var refresh by remember { mutableIntStateOf(0) }
        var query by remember { mutableStateOf("") }
        var playing by remember { mutableStateOf(false) }
        var current by remember { mutableStateOf("") }
        var pos by remember { mutableLongStateOf(0L) }
        var duration by remember { mutableLongStateOf(0L) }
        var shuffle by remember { mutableStateOf(false) }
        var repeat by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
        var error by remember { mutableStateOf("") }
        val c = controller
        LaunchedEffect(tab, onlineEnabled, onlineSearch, query, refresh) {
            if (!onlineEnabled || (tab != "Home" && !(tab == "Search" && onlineSearch))) {
                catalogueLoading = false
                return@LaunchedEffect
            }
            catalogueError = ""
            if (tab == "Search" && query.trim().length < 2) {
                results = emptyList()
                catalogueLoading = false
                return@LaunchedEffect
            }
            catalogueLoading = true
            if (tab == "Search") results = emptyList()
            try {
                if (tab == "Home") trending = provider.trending()
                else {
                    delay(400)
                    results = provider.search(query.trim())
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { catalogueError = "Online catalogue is temporarily unavailable. Try again." }
            finally { catalogueLoading = false }
        }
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
                Song(item.mediaId, item.mediaMetadata.title?.toString() ?: "Track",
                    item.mediaMetadata.artist?.toString().orEmpty(), item.mediaMetadata.artworkUri?.toString().orEmpty(),
                    item.mediaMetadata.extras?.getString("sourcePage").orEmpty())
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
                override fun onPlayerError(e: androidx.media3.common.PlaybackException) { error = "Playback failed. The file or online source may be unavailable." }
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
            if (song.online && !onlineEnabled) return
            c?.run {
                val idx = queue.indexOfFirst { it.uri == song.uri }
                if (idx >= 0) seekTo(idx,0) else { addMediaItem(song.toMediaItem()); seekTo(mediaItemCount-1,0) }
                prepare(); playWhenReady = true
            }
        }
        fun add(song: Song, next: Boolean) {
            if (song.online && !onlineEnabled) return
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
                        TrackArtwork(active, Modifier.size(44.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(active.title,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        IconButton(onClick={ if (playing) c?.pause() else c?.play() }) { Icon(if(playing) Icons.Default.Pause else Icons.Default.PlayArrow,if(playing) "Pause" else "Play") }
                        IconButton(onClick={ c?.seekToNextMediaItem() }) { Icon(Icons.Default.SkipNext,"Next") }
                    }
                }
                NavigationBar(containerColor=ink) {
                    listOf("Home" to Icons.Default.Home, "Search" to Icons.Default.Search,"Library" to Icons.Default.LibraryMusic,"Queue" to Icons.Default.QueueMusic).forEach { (name,icon) ->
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
                fun toggleLike(song: Song) {
                    likes = if (song.uri in likes) likes - song.uri else likes + song.uri
                    prefs.edit().putStringSet("likes",likes).apply()
                }
                when(tab) {
                    "Home", "Search" -> {
                        if (tab == "Search") {
                            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),label={Text("Search songs, artists")},singleLine=true)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                FilterChip(onlineSearch,{onlineSearch=true},label={Text("Online")})
                                FilterChip(!onlineSearch,{onlineSearch=false},label={Text("On device")})
                            }
                        }
                        if (tab=="Search" && !onlineSearch) {
                            LazyColumn {
                                itemsIndexed(library.filter { it.title.contains(query,true) }) { _,song ->
                                    TrackRow(song,song.uri in likes,{play(song)},{toggleLike(song)},{add(song,true)},{add(song,false)})
                                }
                            }
                        } else if (!onlineEnabled) {
                            Card(Modifier.fillMaxWidth(), colors=CardDefaults.cardColors(containerColor=panel)) {
                                Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                                    Text("Explore music online",fontSize=22.sp,fontWeight=FontWeight.Bold)
                                    Text("Connect to Audius to discover music available for third-party playback. Your search terms and playback requests are sent to Audius. No OpenWave account is needed.")
                                    TextButton(onClick={openPage("https://redirect.audius.co/documents/ApiTerms.pdf")}){Text("Audius API terms")}
                                    TextButton(onClick={openPage("https://audius.co/documents/PrivacyPolicy.pdf")}){Text("Audius privacy policy")}
                                    Button(onClick={onlineEnabled=true;prefs.edit().putBoolean("onlineEnabled",true).apply()}) { Text("Agree & enable online music") }
                                    TextButton(onClick={tab="Library"}) { Text("Use local library instead") }
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                                Text(if(tab=="Home")"Trending on Audius" else "Search results",Modifier.weight(1f),fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                                IconButton(onClick={refresh++}){Icon(Icons.Default.Refresh,"Refresh")}
                            }
                            if(catalogueLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if(catalogueError.isNotEmpty()) { Text(catalogueError,color=MaterialTheme.colorScheme.error); TextButton(onClick={refresh++}){Text("Retry")} }
                            val songs=if(tab=="Home") trending else results
                            if(!catalogueLoading && catalogueError.isEmpty() && songs.isEmpty()) Text(if(tab=="Search" && query.trim().length<2)"Enter at least two characters." else "No eligible tracks found.")
                            LazyColumn(Modifier.weight(1f)) {
                                itemsIndexed(songs) { _,song ->
                                    TrackRow(song,song.uri in likes,{play(song)},{toggleLike(song)},{add(song,true)},{add(song,false)})
                                }
                            }
                            TextButton(onClick={
                                onlineEnabled=false
                                prefs.edit().putBoolean("onlineEnabled",false).apply()
                                c?.let { player ->
                                    if(player.currentMediaItem?.mediaId?.startsWith("https://api.audius.co/v1/tracks/")==true) player.pause()
                                    for(i in player.mediaItemCount-1 downTo 0)
                                        if(player.getMediaItemAt(i).mediaId.startsWith("https://api.audius.co/v1/tracks/")) player.removeMediaItem(i)
                                }
                                trending=emptyList();results=emptyList()
                            }) { Text("Disconnect Audius") }
                        }
                    }
                    "Library" -> {
                        Button(onClick={import.launch(arrayOf("audio/*"))},Modifier.fillMaxWidth()) { Icon(Icons.Default.Add,null); Text("Import audio") }
                        Spacer(Modifier.height(12.dp))
                        Text(if(library.isEmpty()) "Add audio files from your device." else "${library.size} local tracks",color=Color(0xFFB2C1CB))
                        LazyColumn {
                            itemsIndexed(library) { _,song ->
                                TrackRow(song,song.uri in likes,{play(song)},{toggleLike(song)},{add(song,true)},{add(song,false)})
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
                        TrackArtwork(active,Modifier.fillMaxWidth().aspectRatio(1f))
                        Spacer(Modifier.height(20.dp))
                        Text(active?.title ?: "Nothing playing",fontSize=24.sp,fontWeight=FontWeight.Bold,maxLines=2)
                        if (active?.artist?.isNotBlank()==true) Text(active.artist,color=Color(0xFFB2C1CB))
                        if (active?.online==true) TextButton(onClick={openPage(active.sourcePage.ifBlank { "https://audius.co" })}){Text("Artist / track on Audius")}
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
