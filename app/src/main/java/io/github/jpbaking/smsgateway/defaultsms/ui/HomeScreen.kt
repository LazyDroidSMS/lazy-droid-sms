package io.github.jpbaking.smsgateway.defaultsms.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jpbaking.smsgateway.GatewayApp
import io.github.jpbaking.smsgateway.R
import io.github.jpbaking.smsgateway.defaultsms.PhoneContact
import io.github.jpbaking.smsgateway.defaultsms.PhoneMessage
import io.github.jpbaking.smsgateway.defaultsms.PhoneThread
import io.github.jpbaking.smsgateway.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A conversation with its people looked up, ready to draw. */
private class Conversation(val thread: PhoneThread, val contact: PhoneContact?, val title: String)

@Composable
private fun conversationRows(app: GatewayApp): List<Conversation>? {
    val flow = remember {
        app.phoneStore.changes().map {
            app.phoneStore.threads().map { t ->
                Conversation(t, t.addresses.singleOrNull()?.let(app.phoneContacts::find), t.addresses.joinToString { app.phoneContacts.nameOrNumber(it) })
            }
        }.flowOn(Dispatchers.IO)
    }
    return flow.collectAsStateWithLifecycle(initialValue = null).value
}

/** Two tabs at the bottom, Conversations and Contacts, as on a Galaxy phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    app: GatewayApp,
    openThread: (Long) -> Unit,
    openNumber: (String) -> Unit,
    openSearch: () -> Unit,
    newMessage: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val rows = conversationRows(app)
    val pinned by app.messagingPrefs.pinned.collectAsStateWithLifecycle()
    val drafts by app.messagingPrefs.drafts.collectAsStateWithLifecycle()
    // Null while not selecting. An empty selection is still selecting, as on Galaxy phones.
    var selection by remember { mutableStateOf<Set<Long>?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val sorted = remember(rows, pinned) { rows?.sortedByDescending { it.thread.id in pinned } }
    val unread = rows?.sumOf { it.thread.unread } ?: 0
    val selected = selection
    BackHandler(enabled = selected != null) { selection = null }
    BackHandler(enabled = selected == null && tab == 1) { tab = 0 }

    val behavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Column(Modifier.fillMaxSize().nestedScroll(behavior.nestedScrollConnection)) {
        CollapsingHeader(
            title = when {
                selected != null -> if (selected.isEmpty()) "Select conversations" else "${selected.size} selected"
                tab == 1 -> "Contacts"
                else -> "Messages"
            },
            subtitle = when {
                selected != null || tab == 1 || unread == 0 -> null
                unread == 1 -> "1 unread message"
                else -> "$unread unread messages"
            },
            behavior = behavior,
            leading = if (selected == null) null else ({
                val all = rows.orEmpty().map { it.thread.id }.toSet()
                Checkbox(
                    checked = all.isNotEmpty() && selected.containsAll(all),
                    onCheckedChange = { selection = if (it) all else emptySet() },
                    modifier = Modifier.semantics { contentDescription = "Select all" },
                )
            }),
        ) {
            if (selected != null) {
                BarIcon(R.drawable.ic_close, "Cancel") { selection = null }
                return@CollapsingHeader
            }
            BarIcon(R.drawable.ic_search, "Search", openSearch)
            Box {
                BarIcon(R.drawable.ic_more, "More options") { menu = true }
                DropdownMenu(menu, onDismissRequest = { menu = false }, shape = RoundedCornerShape(22.dp)) {
                    if (tab == 0) {
                        DropdownMenuItem(text = { Text("Select") }, onClick = { menu = false; selection = emptySet() })
                        DropdownMenuItem(text = { Text("Mark all as read") }, onClick = {
                            menu = false
                            scope.launch(Dispatchers.IO) {
                                rows.orEmpty().filter { it.thread.unread > 0 }.forEach {
                                    app.phoneStore.markRead(it.thread.id)
                                    app.messageNotifier.cancel(it.thread.id)
                                }
                            }
                        })
                    }
                    DropdownMenuItem(text = { Text("Gateway settings") }, onClick = {
                        menu = false
                        context.startActivity(Intent(context, MainActivity::class.java))
                    })
                }
            }
        }

        Box(Modifier.weight(1f)) {
            if (tab == 1) {
                ContactList(app, query = "", onPick = { openNumber(it.number) })
            } else {
                ConversationList(
                    rows = sorted,
                    pinned = pinned,
                    drafts = drafts,
                    selection = selected,
                    onClick = { id ->
                        if (selected == null) openThread(id) else selection = if (id in selected) selected - id else selected + id
                    },
                    onLongClick = { id -> selection = selected.orEmpty() + id },
                )
            }
            if (selected == null && tab == 0) {
                FloatingActionButton(
                    onClick = newMessage,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp),
                ) { Icon(painterResource(R.drawable.ic_edit), contentDescription = "New message") }
            }
        }

        if (selected != null) {
            val allPinned = selected.isNotEmpty() && pinned.containsAll(selected)
            Row(Modifier.fillMaxWidth().navigationBarsPadding().height(64.dp)) {
                val enabled = selected.isNotEmpty()
                BottomAction(R.drawable.ic_pin, if (allPinned) "Unpin" else "Pin to top", enabled, Modifier.weight(1f)) {
                    app.messagingPrefs.setPinned(selected, !allPinned)
                    selection = null
                }
                BottomAction(R.drawable.ic_done_all, "Mark as read", enabled, Modifier.weight(1f)) {
                    selection = null
                    scope.launch(Dispatchers.IO) {
                        selected.forEach { app.phoneStore.markRead(it); app.messageNotifier.cancel(it) }
                    }
                }
                BottomAction(R.drawable.ic_delete, "Delete", enabled, Modifier.weight(1f)) { confirmDelete = true }
            }
        } else {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp)) {
                BottomTab("Conversations", tab == 0, Modifier.weight(1f)) { tab = 0 }
                BottomTab("Contacts", tab == 1, Modifier.weight(1f)) { tab = 1 }
            }
        }
    }

    if (confirmDelete && selected != null) {
        // Groups only have MMS.
        val numbers = rows.orEmpty().map { it.thread }.filter { it.id in selected && !it.isGroup }.mapNotNull { it.addresses.firstOrNull() }
        DeleteDialog(
            title = if (selected.size == 1) "Delete conversation?" else "Delete ${selected.size} conversations?",
            text = "The messages are deleted from this phone for good.",
            inGateway = numbers.isNotEmpty(),
            onDismiss = { confirmDelete = false },
            onConfirm = { alsoGateway ->
                confirmDelete = false
                selection = null
                app.messagingPrefs.forget(selected)
                app.scope.launch(Dispatchers.IO) {
                    selected.forEach { app.phoneStore.deleteThread(it); app.messageNotifier.cancel(it) }
                    if (alsoGateway) numbers.forEach { app.eraser.deleteConversation(it) }
                }
            },
        )
    }
}

@Composable
private fun ConversationList(
    rows: List<Conversation>?,
    pinned: Set<Long>,
    drafts: Map<Long, String>,
    selection: Set<Long>?,
    onClick: (Long) -> Unit,
    onLongClick: (Long) -> Unit,
) {
    if (rows == null) return
    if (rows.isEmpty()) return EmptyText("No messages")
    val state = rememberLazyListState()
    // A new text moves its conversation to the top. Follow it if the list was already there.
    LaunchedEffect(rows.first().thread.id) { if (state.firstVisibleItemIndex <= 1) state.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 96.dp)) {
        itemsIndexed(rows, key = { _, r -> r.thread.id }) { i, row ->
            ConversationRow(
                row,
                pinned = row.thread.id in pinned,
                draft = drafts[row.thread.id],
                selected = selection?.contains(row.thread.id),
                modifier = Modifier.clip(panelShape(i, rows.size)).background(MaterialTheme.colorScheme.surfaceContainer),
                divider = i < rows.lastIndex,
                onClick = { onClick(row.thread.id) },
                onLongClick = { onLongClick(row.thread.id) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    row: Conversation,
    pinned: Boolean,
    draft: String?,
    selected: Boolean?,
    modifier: Modifier,
    divider: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val t = row.thread
    val unread = t.unread > 0
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            if (selected != null) {
                Checkbox(selected, onCheckedChange = null)
                Spacer(Modifier.width(14.dp))
            }
            Avatar(t.addresses.first(), row.contact)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title,
                    fontSize = 17.sp,
                    fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (draft != null) "Draft: $draft" else t.snippet.replace('\n', ' '),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else quiet,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) Icon(painterResource(R.drawable.ic_pin), "Pinned", Modifier.size(14.dp).padding(end = 2.dp), tint = quiet)
                    Text(listTime(t.date), fontSize = 12.sp, color = quiet)
                }
                Spacer(Modifier.height(5.dp))
                when {
                    t.failed -> Icon(painterResource(R.drawable.ic_error), "Not sent", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                    unread -> Badge(t.unread)
                    else -> Spacer(Modifier.height(20.dp))
                }
            }
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 74.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Badge(count: Int) {
    Box(
        Modifier.height(20.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else "$count",
            fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun BottomTab(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxSize().clickable(role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Text(
            label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            Modifier.padding(top = 3.dp).width(28.dp).height(2.dp)
                .background(if (selected) MaterialTheme.colorScheme.onSurface else androidx.compose.ui.graphics.Color.Transparent),
        )
    }
}

@Composable
private fun BottomAction(icon: Int, label: String, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    Column(
        modifier.fillMaxSize().clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(22.dp), tint = color)
        Text(label, fontSize = 12.sp, color = color)
    }
}

@Composable
internal fun ContactList(app: GatewayApp, query: String, onPick: (PhoneContact) -> Unit) {
    val contacts by produceState<List<PhoneContact>?>(null, query) {
        if (query.isNotEmpty()) delay(120)
        value = withContext(Dispatchers.IO) { app.phoneContacts.list(query) }
    }
    val list = contacts ?: return
    if (list.isEmpty()) return EmptyText(if (query.isEmpty()) "No contacts" else "No matching contacts")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)) {
        itemsIndexed(list) { i, c ->
            Column(
                Modifier.clip(panelShape(i, list.size)).background(MaterialTheme.colorScheme.surfaceContainer).clickable { onPick(c) },
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.number, c, size = 40.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(c.name, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(c.label, app.phoneContacts.format(c.number)).joinToString("  "),
                            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (i < list.lastIndex) HorizontalDivider(Modifier.padding(start = 70.dp, end = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** A rounded text field with a Back arrow, for searching and picking a recipient. */
@Composable
internal fun SearchBar(value: String, onChange: (String) -> Unit, hint: String, back: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BarIcon(R.drawable.ic_arrow_back, "Back", back)
        Row(
            Modifier.weight(1f).height(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value, onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.weight(1f).focusRequester(focus),
                decorationBox = { field ->
                    if (value.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    field()
                },
            )
            if (value.isNotEmpty()) BarIcon(R.drawable.ic_close, "Clear") { onChange("") }
        }
        trailing()
    }
}

@Composable
internal fun SearchScreen(app: GatewayApp, back: () -> Unit, open: (Long, String?) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val rows = conversationRows(app).orEmpty()
    val q = query.trim()
    val people = if (q.isEmpty()) emptyList() else rows.filter { r ->
        r.title.contains(q, ignoreCase = true) || r.thread.addresses.any { it.contains(q) }
    }
    val hits by produceState(emptyList<Pair<PhoneMessage, String>>(), q) {
        if (q.isEmpty()) { value = emptyList(); return@produceState }
        delay(200)
        value = withContext(Dispatchers.IO) {
            app.phoneStore.search(q).map { it to app.phoneContacts.nameOrNumber(it.address) }
        }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        SearchBar(query, { query = it }, "Search messages", back)
        if (q.isNotEmpty() && people.isEmpty() && hits.isEmpty()) return@Column EmptyText("No results")
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            if (people.isNotEmpty()) item { PanelTitle("Conversations") }
            itemsIndexed(people) { i, r ->
                HitRow(r.title, r.thread.snippet, r.thread.date, i, people.size) { open(r.thread.id, null) }
            }
            if (hits.isNotEmpty()) item { PanelTitle("Messages") }
            itemsIndexed(hits) { i, (m, name) ->
                HitRow(name, m.body, m.date, i, hits.size) { open(m.threadId, m.uri.toString()) }
            }
        }
    }
}

@Composable
internal fun PanelTitle(text: String) {
    Text(
        text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 8.dp),
    )
}

@Composable
private fun HitRow(title: String, text: String, date: Long, index: Int, count: Int, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(panelShape(index, count)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 11.dp),
    ) {
        Row {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(listTime(date), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(text.replace('\n', ' '), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun NewMessageScreen(app: GatewayApp, back: () -> Unit, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val number = query.filterNot { it in " -()." }.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() || c in "+*#" } }
    Column(Modifier.fillMaxSize().imePadding()) {
        SearchBar(query, { query = it }, "Recipient", back)
        if (number != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).clip(RoundedCornerShape(26.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).clickable { open(number) }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(number, null, size = 40.dp)
                Spacer(Modifier.width(14.dp))
                Text("Send to ${app.phoneContacts.format(number)}", fontSize = 17.sp)
            }
        }
        ContactList(app, query, onPick = { open(it.number) })
    }
}
