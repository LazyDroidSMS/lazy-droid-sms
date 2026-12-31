package io.github.jpbaking.smsgateway.defaultsms.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.BlockedNumberContract.BlockedNumbers
import android.provider.ContactsContract
import android.telephony.SmsMessage
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.R
import io.github.jpbaking.smsgateway.data.Erased
import io.github.jpbaking.smsgateway.defaultsms.Attachment
import io.github.jpbaking.smsgateway.defaultsms.OneTimeCode
import io.github.jpbaking.smsgateway.defaultsms.PhoneContact
import io.github.jpbaking.smsgateway.defaultsms.PhoneMessage
import io.github.jpbaking.smsgateway.defaultsms.SendState
import io.github.jpbaking.smsgateway.defaultsms.copyCode
import io.github.jpbaking.smsgateway.defaultsms.mms.MmsDownloader
import io.github.jpbaking.smsgateway.defaultsms.sendFromPhone
import io.github.jpbaking.smsgateway.defaultsms.simForReply
import io.github.jpbaking.smsgateway.sms.SimInfo
import io.github.jpbaking.smsgateway.ui.ConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val PAGE = 200

private class Loaded(val messages: List<PhoneMessage>, val people: Map<String, PhoneContact?>, val addresses: List<String>)

@Composable
internal fun ThreadScreen(app: GatewayApp, threadId: Long, focus: String?, back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var limit by rememberSaveable { mutableIntStateOf(if (focus == null) PAGE else 5_000) }
    val flow = remember(limit) {
        app.phoneStore.changes().map {
            val messages = app.phoneStore.messages(threadId, limit)
            // A conversation without messages yet isn't in the list, but its people are known.
            val addresses = app.phoneStore.recipientsOf(threadId)
            Loaded(messages, (messages.map { it.address } + addresses).distinct().associateWith(app.phoneContacts::find), addresses)
        }.flowOn(Dispatchers.IO)
    }
    val loaded by flow.collectAsStateWithLifecycle(initialValue = null)
    val messages = loaded?.messages.orEmpty()
    val addresses = loaded?.addresses.orEmpty()
    val group = addresses.size > 1
    val address = addresses.firstOrNull().orEmpty()

    // While it's on screen its texts are read, and need no notification.
    val newest = messages.firstOrNull { it.incoming }?.uri
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(threadId) {
        app.messageNotifier.visibleThread = threadId
        resumed = true
        onPauseOrDispose {
            app.messageNotifier.visibleThread = null
            resumed = false
        }
    }
    LaunchedEffect(newest, resumed) {
        if (resumed) withContext(Dispatchers.IO) { app.phoneStore.markRead(threadId); app.messageNotifier.cancel(threadId) }
    }

    val sims = remember(resumed) { app.sims.activeSims() }
    var pickedSim by rememberSaveable { mutableStateOf<Int?>(null) }
    val lastSim = messages.firstOrNull { m -> sims.any { it.subscriptionId == m.subscriptionId } }?.subscriptionId
    val sim = remember(pickedSim, lastSim, sims) { app.simForReply(pickedSim ?: lastSim) }

    var draft by rememberSaveable { mutableStateOf(app.messagingPrefs.drafts.value[threadId].orEmpty()) }
    val latestDraft by rememberUpdatedState(draft)
    LifecycleResumeEffect(threadId) { onPauseOrDispose { app.messagingPrefs.setDraft(threadId, latestDraft) } }

    val listState = rememberLazyListState()
    LaunchedEffect(messages.firstOrNull()?.uri) { if (listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0) }
    var focused by rememberSaveable { mutableStateOf(focus == null) }
    LaunchedEffect(messages.isNotEmpty()) {
        if (focused) return@LaunchedEffect
        val index = messages.indexOfFirst { it.uri.toString() == focus }
        if (index >= 0) { listState.scrollToItem(index); focused = true }
    }
    val nearEnd by remember { derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= listState.layoutInfo.totalItemsCount - 20 } }
    LaunchedEffect(nearEnd, messages.size) { if (nearEnd && messages.size >= limit) limit += PAGE }

    fun send(text: String, using: SimInfo?) {
        // In the app's scope: leaving the screen must not stop a text halfway.
        app.scope.launch { app.sendFromPhone(address, text, using) }
    }

    Column(Modifier.fillMaxSize()) {
        ThreadBar(app, address, loaded?.people?.get(address), addresses.joinToString { app.phoneContacts.nameOrNumber(it) }, group, back) { alsoGateway ->
            app.messagingPrefs.forget(setOf(threadId))
            draft = ""
            app.scope.launch(Dispatchers.IO) {
                app.phoneStore.deleteThread(threadId)
                if (alsoGateway) app.eraser.deleteConversation(address)
            }
            back()
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        ) {
            itemsIndexed(messages, key = { _, m -> m.uri.toString() }) { i, m ->
                val older = messages.getOrNull(i + 1)
                val newer = messages.getOrNull(i - 1)
                val newDay = older == null || !sameDay(older.date, m.date)
                Column {
                    if (newDay) DayLabel(m.date)
                    Bubble(
                        m,
                        first = newDay || !m.follows(older),
                        last = newer == null || !newer.follows(m) || !sameDay(newer.date, m.date),
                        showState = i == messages.indexOfFirst { !it.incoming },
                        sender = if (group && m.incoming) loaded?.people?.get(m.address)?.name ?: app.phoneContacts.format(m.address) else null,
                        simLabel = if (sims.size > 1) sims.firstOrNull { it.subscriptionId == m.subscriptionId }?.let { "SIM ${it.slot + 1}" } else null,
                        onDelete = { alsoGateway ->
                            app.scope.launch(Dispatchers.IO) {
                                app.phoneStore.delete(m.uri)
                                val problem = if (!alsoGateway) null else when (app.eraser.deleteCopyOf(m.address, m.body, m.incoming, m.date)) {
                                    Erased.DONE -> null
                                    Erased.NOT_FOUND -> "The gateway has no copy of it"
                                    Erased.STILL_SENDING -> "The gateway keeps its copy, because it's still being sent"
                                }
                                problem?.let { withContext(Dispatchers.Main) { toast(context.applicationContext, it) } }
                            }
                        },
                        onResend = {
                            app.scope.launch(Dispatchers.IO) {
                                app.phoneStore.delete(m.uri)
                                app.sendFromPhone(m.address, m.body, app.simForReply(m.subscriptionId))
                            }
                        },
                        onDownload = {
                            scope.launch(Dispatchers.IO) {
                                val started = MmsDownloader.start(context.applicationContext, m.uri, m.subscriptionId)
                                if (!started) withContext(Dispatchers.Main) { toast(context, "Couldn't start the download") }
                            }
                        },
                    )
                }
            }
        }
        when {
            loaded == null -> Unit
            group -> Notice("Replying to a group isn't supported yet.")
            address.any(Char::isLetter) -> Notice("This sender can't receive replies.")
            else -> Composer(draft, { draft = it }, sim, sims, onPickSim = { pickedSim = it.subscriptionId }) {
                send(draft.trim(), sim)
                draft = ""
                app.messagingPrefs.setDraft(threadId, "")
            }
        }
    }
}

/** Same side, same person, and within a minute: drawn as one block. */
private fun PhoneMessage.follows(older: PhoneMessage?): Boolean =
    older != null && incoming == older.incoming && address == older.address && date - older.date < 60_000

@Composable
private fun ThreadBar(app: GatewayApp, address: String, contact: PhoneContact?, title: String, group: Boolean, back: () -> Unit, onDelete: (alsoGateway: Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    val callable = !group && address.isNotEmpty() && address.none(Char::isLetter)
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarIcon(R.drawable.ic_arrow_back, "Back", back)
        Avatar(address, contact, size = 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (contact != null && !group) {
                Text(app.phoneContacts.format(address), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (callable) BarIcon(R.drawable.ic_call, "Call") { open(context, Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", address, null))) }
        Box {
            BarIcon(R.drawable.ic_more, "More options") { menu = true }
            DropdownMenu(menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(22.dp)) {
                if (callable) {
                    DropdownMenuItem(text = { Text(if (contact == null) "Add to contacts" else "View contact") }, onClick = {
                        menu = false
                        open(
                            context,
                            if (contact == null) {
                                Intent(Intent.ACTION_INSERT_OR_EDIT).setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                                    .putExtra(ContactsContract.Intents.Insert.PHONE, address)
                            } else {
                                @Suppress("DEPRECATION")
                                Intent(ContactsContract.Intents.SHOW_OR_CREATE_CONTACT, Uri.fromParts("tel", address, null))
                            },
                        )
                    })
                    DropdownMenuItem(text = { Text("Block number") }, onClick = { menu = false; confirmBlock = true })
                }
                DropdownMenuItem(text = { Text("Delete conversation") }, onClick = { menu = false; confirmDelete = true })
            }
        }
    }
    if (confirmDelete) {
        DeleteDialog(
            title = "Delete conversation?",
            text = "The messages are deleted from this phone for good.",
            inGateway = !group,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDelete(it) },
        )
    }
    if (confirmBlock) {
        ConfirmDialog(
            title = "Block $title?",
            text = "Android then drops calls and texts from this number. The gateway doesn't get them either, " +
                "so they don't reach your webhooks or the API. Unblock it in the Phone app's settings.",
            confirmLabel = "Block",
            onDismiss = { confirmBlock = false },
            onConfirm = {
                confirmBlock = false
                scope.launch {
                    val blocked = withContext(Dispatchers.IO) {
                        runCatching {
                            val values = ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, address) }
                            context.contentResolver.insert(BlockedNumbers.CONTENT_URI, values)
                        }.getOrNull() != null
                    }
                    toast(context, if (blocked) "Number blocked" else "Couldn't block the number")
                }
            },
        )
    }
}

@Composable
private fun DayLabel(millis: Long) {
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        Text(longDate(millis), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The time sits beside the bubble, on the inner side, at the end of each block. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: PhoneMessage,
    first: Boolean,
    last: Boolean,
    showState: Boolean,
    sender: String?,
    simLabel: String?,
    onDelete: (alsoGateway: Boolean) -> Unit,
    onResend: () -> Unit,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val failed = m.state == SendState.FAILED
    val big = 22.dp
    val small = 6.dp
    val shape = if (m.incoming) {
        RoundedCornerShape(topStart = if (first) big else small, topEnd = big, bottomEnd = big, bottomStart = if (last) big else small)
    } else {
        RoundedCornerShape(topStart = big, topEnd = if (first) big else small, bottomEnd = if (last) big else small, bottomStart = big)
    }

    @Composable
    fun Side() {
        if (failed) {
            Icon(painterResource(R.drawable.ic_error), "Not sent. Tap the message to try again", Modifier.padding(8.dp).size(20.dp), tint = colors.error)
        } else if (last) {
            Column(Modifier.padding(horizontal = 7.dp, vertical = 3.dp), horizontalAlignment = if (m.incoming) Alignment.Start else Alignment.End) {
                val state = when (m.state) {
                    SendState.SENDING -> "Sending…"
                    SendState.DELIVERED -> "Delivered".takeIf { showState }
                    else -> null
                }
                state?.let { Text(it, fontSize = 11.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant) }
                simLabel?.let { Text(it, fontSize = 11.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant) }
                Text(clockTime(m.date), fontSize = 11.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant)
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = if (first) 8.dp else 2.dp), horizontalAlignment = if (m.incoming) Alignment.Start else Alignment.End) {
        if (sender != null && first) {
            Text(sender, fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, bottom = 3.dp))
        }
        Row(verticalAlignment = Alignment.Bottom) {
            if (!m.incoming) Side()
            Box(Modifier.weight(1f, fill = false)) {
                Column(
                    Modifier.widthIn(max = 290.dp).clip(shape)
                        .background(if (m.incoming) colors.surfaceContainerHigh else colors.primaryContainer)
                        .combinedClickable(
                            onClick = { if (failed) onResend() else if (m.notDownloaded) onDownload() },
                            onLongClick = { menu = true },
                            onLongClickLabel = "Message options",
                        ),
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        LocalContentColor provides if (m.incoming) colors.onSurface else colors.onPrimaryContainer,
                    ) {
                        m.attachments.forEach { AttachmentView(it) { menu = true } }
                        val text = if (m.notDownloaded) "Multimedia message. Tap to download" else m.body
                        if (text.isNotEmpty()) {
                            Text(
                                remember(text) { linked(text) },
                                fontSize = 16.sp, lineHeight = 22.sp,
                                modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
                DropdownMenu(menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(22.dp)) {
                    if (failed) DropdownMenuItem(text = { Text("Send again") }, onClick = { menu = false; onResend() })
                    OneTimeCode.find(m.body)?.takeIf { m.incoming }?.let { code ->
                        DropdownMenuItem(text = { Text("Copy code $code") }, onClick = { menu = false; copyCode(context, code) })
                    }
                    if (m.body.isNotEmpty()) {
                        DropdownMenuItem(text = { Text("Copy text") }, onClick = {
                            menu = false
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Message", m.body))
                        })
                        DropdownMenuItem(text = { Text("Share") }, onClick = {
                            menu = false
                            open(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.body), null))
                        })
                    }
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; confirmDelete = true })
                }
            }
            if (m.incoming) Side()
        }
    }
    if (confirmDelete) {
        DeleteDialog(
            title = "Delete message?",
            text = "It's deleted from this phone for good.",
            inGateway = !m.isMms,
            onDismiss = { confirmDelete = false },
            onConfirm = { confirmDelete = false; onDelete(it) },
        )
    }
}

/** What other apps may be asked to open. An installer or a browser would run what a stranger sent, so anything not listed stays closed. */
internal fun isSafeAttachmentMime(mime: String): Boolean {
    val type = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
    return SAFE_MEDIA.any { type.length > it.length && type.startsWith(it) } || type in SAFE_DOCUMENTS
}

private val SAFE_MEDIA = listOf("image/", "video/", "audio/")
private val SAFE_DOCUMENTS = setOf("text/plain", "application/pdf", "text/x-vcard", "text/vcard", "text/x-vcalendar", "text/calendar")

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AttachmentView(a: Attachment, onLongClick: () -> Unit) {
    if (!isSafeAttachmentMime(a.mimeType)) {
        Text("Attachment (${a.mimeType}) — can't be opened directly", modifier = Modifier.padding(horizontal = 15.dp, vertical = 10.dp))
        return
    }
    val context = LocalContext.current
    val view = {
        open(context, Intent(Intent.ACTION_VIEW).setDataAndType(a.uri, a.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    if (a.isImage) {
        val image by produceState<ImageBitmap?>(null, a.uri) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, a.uri)) { decoder, info, _ ->
                        // Pictures come from strangers: never decode one bigger than it's shown.
                        decoder.setTargetSampleSize(maxOf(1, maxOf(info.size.width, info.size.height) / 1024))
                    }.asImageBitmap()
                }.getOrNull()
            }
        }
        image?.let {
            Image(
                it, contentDescription = "Picture", contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp).combinedClickable(onClick = view, onLongClick = onLongClick),
            )
            return
        }
    }
    Text(
        when {
            a.isImage -> "Picture"
            a.mimeType.startsWith("video/") -> "Video. Tap to open"
            a.mimeType.startsWith("audio/") -> "Audio. Tap to open"
            "vcard" in a.mimeType -> "Contact card. Tap to open"
            else -> "Attachment (${a.mimeType}). Tap to open"
        },
        modifier = Modifier.clickable(onClick = view).padding(horizontal = 15.dp, vertical = 10.dp),
    )
}

/** Web addresses, email addresses and phone numbers become links. */
private fun linked(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val spannable = SpannableString(text)
    Linkify.addLinks(spannable, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES or Linkify.PHONE_NUMBERS)
    val style = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
    for (span in spannable.getSpans(0, text.length, URLSpan::class.java)) {
        addLink(LinkAnnotation.Url(span.url, style), spannable.getSpanStart(span), spannable.getSpanEnd(span))
    }
}

@Composable
private fun Notice(text: String) {
    Text(
        text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
}

@Composable
private fun Composer(draft: String, onDraft: (String) -> Unit, sim: SimInfo?, sims: List<SimInfo>, onPickSim: (SimInfo) -> Unit, onSend: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var pick by remember { mutableStateOf(false) }
    val length = remember(draft) { if (draft.isEmpty()) null else SmsMessage.calculateLength(draft, false) }
    Row(
        Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(colors.surfaceContainer),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (sims.size > 1 && sim != null) {
                Box {
                    Row(
                        Modifier.clickable { pick = true }.padding(start = 14.dp, end = 4.dp, top = 14.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_sim), "Send with SIM", Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                        Text("${sim.slot + 1}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(pick, onDismissRequest = { pick = false }, shape = RoundedCornerShape(22.dp)) {
                        sims.forEach { s ->
                            DropdownMenuItem(
                                text = { Text(listOfNotNull("SIM ${s.slot + 1}", s.displayName ?: s.carrierName).joinToString("  ")) },
                                onClick = { pick = false; onPickSim(s) },
                            )
                        }
                    }
                }
            }
            BasicTextField(
                draft, onDraft,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f).padding(start = 18.dp, end = 8.dp, top = 13.dp, bottom = 13.dp),
                decorationBox = { field ->
                    if (draft.isEmpty()) Text("Text message", color = colors.onSurfaceVariant)
                    field()
                },
            )
            // Parts and characters left, once it matters what a text costs.
            if (length != null && (length[0] > 1 || length[2] <= 20)) {
                Text("${length[2]}/${length[0]}", fontSize = 11.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(end = 14.dp, bottom = 16.dp))
            }
        }
        if (draft.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = onSend,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(colors.primaryContainer, colors.onPrimaryContainer),
            ) { Icon(painterResource(R.drawable.ic_send), contentDescription = "Send") }
        }
    }
}

private fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

private fun open(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        toast(context, "No app found for this")
    } catch (e: SecurityException) {
        toast(context, "Android didn't allow opening this")
    }
}
