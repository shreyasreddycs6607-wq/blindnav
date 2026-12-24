package com.blindnav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blindnav.core.Command
import com.blindnav.core.Phone
import kotlinx.coroutines.delay

private val BnScheme = darkColorScheme(
    primary = Bn.Neon, onPrimary = Bn.Bg, background = Bn.Bg, onBackground = Bn.Tx, surface = Bn.Card, onSurface = Bn.Tx,
)

@Composable
fun AppUi(c: AppController) {
    BackHandler { c.back() }
    MaterialTheme(colorScheme = BnScheme) {
        var splash by remember { mutableStateOf(true) }
        LaunchedEffect(Unit) { delay(1800); splash = false }
        Box(
            Modifier.fillMaxSize().background(Bn.Bg).drawBehind {
                drawRect(Brush.radialGradient(listOf(Bn.Em.copy(alpha = 0.6f), Color.Transparent), Offset(size.width / 2, 0f), size.width * 0.95f))
            },
        ) {
            if (splash) Splash() else Content(c)
        }
    }
}

@Composable
private fun Splash() {
    Column(
        Modifier.fillMaxSize().padding(28.dp).semantics { contentDescription = "BlindNav. See beyond vision." },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Emblem(230.dp)
        Spacer(Modifier.height(32.dp))
        Cinzel("BLINDNAV", 38.sp, spacing = 8.sp)
        Spacer(Modifier.height(12.dp))
        GoldRule()
        Spacer(Modifier.height(12.dp))
        Hud("See beyond vision", 15.sp, Bn.Ti)
        Spacer(Modifier.height(48.dp))
        Hud("YGGDRASIL · initialising", 12.sp)
    }
}

@Composable
private fun Content(c: AppController) {
    BackHandler(enabled = c.screen != Screen.HOME) { c.go(Screen.HOME) }
    if (c.screen == Screen.HOME) Home(c)
    else Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Header("Settings") { c.go(Screen.HOME) }
        SettingsUi(c)
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, Bn.Line, RoundedCornerShape(16.dp))
                .clickable(onClickLabel = "Back to home", onClick = onBack).semantics { contentDescription = "Back" },
            contentAlignment = Alignment.Center,
        ) { BnIcon(BnIcons.BACK, Bn.Tx, 26.dp) }
        Column(Modifier.semantics { heading() }) {
            Hud("YGGDRASIL", 11.sp, Bn.Gold)
            Text(title, color = Bn.Tx, fontFamily = BnFont.Inter, fontWeight = FontWeight.Bold, fontSize = 26.sp)
        }
    }
}

@Composable
private fun Note(text: String) = BnCard(border = Bn.Line) { BnText(text, 15.sp, Bn.Tx2) }

/** Three controls only: speak (almost the whole screen), Ultimate Assistant, S O S. Everything else is spoken. */
@Composable
private fun Home(c: AppController) {
    val hub = (c.activity.application as BlindNavApp).hub
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Cinzel("BLINDNAV", 19.sp, Modifier.semantics { heading() }, 3.sp)
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = "Open settings") { c.go(Screen.SETTINGS) }
                    .semantics { contentDescription = "Settings" },
                contentAlignment = Alignment.Center,
            ) { BnIcon(BnIcons.GEAR, Bn.Ti, 26.dp) }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(28.dp)).background(Bn.Card)
                .border(1.5.dp, if (hub.listening) Bn.Neon else Bn.Line, RoundedCornerShape(28.dp))
                .clickable(role = Role.Button, onClickLabel = if (hub.listening) "Switch the microphone off" else "Switch the microphone on") { hub.toggleMic() }.padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly,
        ) {
            Pill(when { c.liveOn && c.navOn -> "Guidance and navigation on"; c.liveOn -> "Guidance on"; c.navOn -> "Navigation on"; else -> "Ready" }, dot = if (c.liveOn || c.navOn) Bn.Neon else Bn.Ti)
            Emblem(190.dp, description = "")
            Text(if (hub.listening) "Listening. Tap to stop" else "Tap to talk", color = Bn.Tx, fontFamily = BnFont.Inter, fontWeight = FontWeight.Bold, fontSize = 28.sp)
            Text(hub.status.ifEmpty { "Tap, then say help to hear what I can do." }, color = Bn.Tx2, fontFamily = BnFont.Inter, fontSize = 17.sp,
                textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(20.dp)).background(if (hub.ultimate) Bn.Em else Bn.Card)
                .border(1.5.dp, if (hub.ultimate) Bn.Neon else Bn.Gold, RoundedCornerShape(20.dp))
                .toggleable(hub.ultimate, role = Role.Switch) { hub.switchUltimate(it) }.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.weight(1f)) {
                BnText("Ultimate Assistant", 20.sp, weight = FontWeight.Bold)
                BnText(when {
                    hub.ultimate && !hub.connected -> "Waiting for you to allow it in accessibility settings"
                    hub.ultimate -> "Reading the screen and notifications"
                    else -> "Reads and controls the whole phone"
                }, 14.sp, Bn.Tx2)
            }
            Switch(hub.ultimate, onCheckedChange = null)
        }
        if (c.sosActive) BnButton("CANCEL S O S", style = BtnStyle.Secondary, height = 84.dp) { c.cancelSos() }
        else BnButton("S O S", style = BtnStyle.Danger, icon = BnIcons.PHONE, height = 84.dp) { hub.handle(Command.Sos) }
        if (c.sharing) {
            val until = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(c.shareUntilMs))
            BnText("Sharing your live location until $until. Say stop sharing to end it.", 15.sp, Bn.Tx2)
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Bn.Tx, unfocusedTextColor = Bn.Tx, focusedBorderColor = Bn.Neon, unfocusedBorderColor = Bn.Ti,
    cursorColor = Bn.Neon, focusedLabelColor = Bn.Neon, unfocusedLabelColor = Bn.Tx2,
)

@Composable
private fun SettingsUi(c: AppController) {
    val s = c.settings
    var refresh by remember { mutableIntStateOf(0) }
    var url by remember { mutableStateOf(s.backendUrl) }
    var key by remember { mutableStateOf(s.registerKey) }
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    @Suppress("UNUSED_EXPRESSION") refresh

    SectionLabel("Voice and language")
    BnRow("Language", BnIcons.EXPLORE, Settings.nameOf(s.language)) { c.cycleLanguage(); refresh++ }
    BnRow("Speech slower", BnIcons.SPEAKER, "%.1f×".format(s.speechRate)) { c.changeRate(-0.2f); refresh++ }
    BnRow("Speech faster", BnIcons.SPEAKER, "%.1f×".format(s.speechRate)) { c.changeRate(0.2f); refresh++ }
    SectionLabel("Privacy and AI")
    BnRow("Cloud features", BnIcons.SHIELD, if (s.cloudEnabled) "On" else "Off") { c.toggleCloud(); refresh++ }
    OutlinedTextField(url, { url = it; s.backendUrl = it }, label = { Text("Server address, e.g. http://192.168.1.5:8000") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors())
    OutlinedTextField(key, { key = it; s.registerKey = it }, label = { Text("Server key, if your server needs one") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors())
    SectionLabel("Emergency")
    BnRow("S O S opens", BnIcons.PHONE, if (s.sosMethod == "whatsapp") "WhatsApp" else "Phone call", danger = true) { c.toggleSosMethod(); refresh++ }
    BnRow("Share live location", BnIcons.NAVIGATE, "${s.shareHours} hours") { c.cycleShareHours(); refresh++ }
    s.contacts.forEach { ct -> BnRow("Remove ${ct.name}, ${ct.number}", BnIcons.USER, danger = true) { s.contacts = s.contacts - ct; refresh++ } }
    OutlinedTextField(name, { name = it }, label = { Text("Contact name") }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors())
    OutlinedTextField(number, { number = it }, label = { Text("Mobile number, e.g. 9876543210") },
        modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors())
    BnButton("Add contact", style = BtnStyle.Gold, icon = BnIcons.USER) {
        val n = Phone.normalise(number)
        if (name.isNotBlank() && n != null) {
            s.contacts = s.contacts + Contact(name.trim(), n); name = ""; number = ""; refresh++
        } else c.alerter.say("Enter a name and a ten digit mobile number, or a number with its country code.")
    }
    SectionLabel("Privacy")
    PrivacyUi(c)
}

/** Shown at the end of Settings. */
@Composable
private fun PrivacyUi(c: AppController) {
    var refresh by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION") refresh
    Note("Obstacle detection runs on this phone and never sends pictures anywhere.")
    Note("Describe, ask, navigation and Kannada or Telugu reading send a photo or text to the BlindNav server only when you use them, and only if cloud features are on.")
    Note("Weather asks Open-Meteo directly from this phone, with your position rounded to about a kilometre. If the server cannot look up a place, the phone's own map service, usually Google's, does. If it cannot plan a walk, the phone sends start and destination directly to the OpenStreetMap route service.")
    Note("The server forwards photos to an AI provider. Do not photograph documents with private details such as bank or identity numbers.")
    Note("Ultimate Assistant reads the screen on the phone itself. Screen text is sent to the server only when you say summarise or ask a question over another app. Passwords are never read. While it is on, the microphone listens all the time through the phone's own speech service, which may use the internet.")
    Note("After an S O S, your position is sent to your server every 15 seconds. Anyone who has the share link can see where you are until it expires or you stop sharing. The link is sent only to your emergency contact.")
    Note("Settings and contacts stay on this phone. The server keeps only your latest shared position, in memory, until the share ends.")
    BnButton("Delete all my data", style = BtnStyle.Danger, icon = BnIcons.STOP) { c.deleteAllData(); refresh++ }
}
