package com.example.ai_chat

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.lifecycleScope
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.text.SimpleDateFormat
import java.util.*

// Data class for chat messages
data class ChatMessage(
    val message: String,
    val isAI: Boolean,
    val timestamp: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString()
)

// Settings data class
data class ChatSettings(
    val model: String = "openai/gpt-3.5-turbo",
    val maxTokens: Int = 150,
    val temperature: Double = 0.7
)

class MainActivity : ComponentActivity() {

    // Firebase
    private lateinit var auth: FirebaseAuth
    private val db = FirebaseFirestore.getInstance()

    // OpenAI client with timeout settings
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Store API key securely - consider using BuildConfig or encrypted storage
    private val apiKey = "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"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        auth = FirebaseAuth.getInstance()

        setContent {
            MaterialTheme {
                var email by remember { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                var message by remember { mutableStateOf("") }
                var chatMessages by remember { mutableStateOf(listOf<ChatMessage>()) }
                var isLoggedIn by remember { mutableStateOf(auth.currentUser != null) }
                var error by remember { mutableStateOf("") }
                var isLoading by remember { mutableStateOf(false) }
                var isSending by remember { mutableStateOf(false) }
                var isLoadingHistory by remember { mutableStateOf(false) }
                var showSettings by remember { mutableStateOf(false) }
                var settings by remember { mutableStateOf(ChatSettings()) }

                // Load chat history when user is already logged in
                LaunchedEffect(Unit) {
                    if (auth.currentUser != null && chatMessages.isEmpty()) {
                        isLoadingHistory = true
                        loadChatHistory { messages ->
                            chatMessages = messages
                            isLoadingHistory = false
                        }
                    }
                }

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (!isLoggedIn) {
                        LoginScreen(
                            email = email,
                            password = password,
                            onEmailChange = { email = it },
                            onPasswordChange = { password = it },
                            error = error,
                            isLoading = isLoading,
                            onSignUp = {
                                if (email.isBlank() || password.isBlank()) {
                                    error = "Please fill in both email and password"
                                    return@LoginScreen
                                }

                                if (password.length < 6) {
                                    error = "Password must be at least 6 characters"
                                    return@LoginScreen
                                }

                                isLoading = true
                                error = ""

                                auth.createUserWithEmailAndPassword(email, password)
                                    .addOnCompleteListener { task ->
                                        isLoading = false
                                        if (task.isSuccessful) {
                                            isLoggedIn = true
                                            error = ""
                                            loadChatHistory { messages ->
                                                chatMessages = messages
                                            }
                                        } else {
                                            error = task.exception?.message ?: "Sign up failed"
                                        }
                                    }
                            },
                            onLogin = {
                                if (email.isBlank() || password.isBlank()) {
                                    error = "Please fill in both email and password"
                                    return@LoginScreen
                                }

                                isLoading = true
                                error = ""

                                auth.signInWithEmailAndPassword(email, password)
                                    .addOnCompleteListener { task ->
                                        isLoading = false
                                        if (task.isSuccessful) {
                                            isLoggedIn = true
                                            error = ""
                                            isLoadingHistory = true
                                            loadChatHistory { messages ->
                                                chatMessages = messages
                                                isLoadingHistory = false
                                            }
                                        } else {
                                            error = task.exception?.message ?: "Login failed"
                                        }
                                    }
                            }
                        )
                    } else {
                        if (showSettings) {
                            SettingsScreen(
                                settings = settings,
                                onSettingsChange = { settings = it },
                                onBack = { showSettings = false }
                            )
                        } else {
                            ChatScreen(
                                messages = chatMessages,
                                currentMessage = message,
                                onMessageChange = { message = it },
                                isSending = isSending,
                                isLoadingHistory = isLoadingHistory,
                                settings = settings,
                                onSendMessage = {
                                    if (message.isNotBlank() && !isSending) {
                                        val userMessage = ChatMessage(message, false)
                                        chatMessages = chatMessages + userMessage

                                        auth.currentUser?.uid?.let { uid ->
                                            saveMessage(uid, message, false)
                                        }

                                        val currentMessage = message
                                        message = ""
                                        isSending = true

                                        lifecycleScope.launch {
                                            try {
                                                val aiResponse = sendMessageAsync(currentMessage, settings)
                                                val aiMessage = ChatMessage(aiResponse, true)
                                                chatMessages = chatMessages + aiMessage

                                                auth.currentUser?.uid?.let { uid ->
                                                    saveMessage(uid, aiResponse, true)
                                                }
                                            } catch (e: Exception) {
                                                val errorMessage = ChatMessage("Sorry, there was an error: ${e.message}", true)
                                                chatMessages = chatMessages + errorMessage
                                            } finally {
                                                isSending = false
                                            }
                                        }
                                    }
                                },
                                onLogout = {
                                    auth.signOut()
                                    isLoggedIn = false
                                    chatMessages = emptyList()
                                },
                                onReloadHistory = {
                                    isLoadingHistory = true
                                    loadChatHistory { messages ->
                                        chatMessages = messages
                                        isLoadingHistory = false
                                    }
                                },
                                onClearHistory = {
                                    clearChatHistory {
                                        chatMessages = emptyList()
                                    }
                                },
                                onShowSettings = { showSettings = true }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun saveMessage(userId: String, msg: String, isAI: Boolean) {
        try {
            val data = hashMapOf(
                "userId" to userId,
                "message" to msg,
                "isAI" to isAI,
                "timestamp" to System.currentTimeMillis()
            )

            db.collection("messages").add(data)
        } catch (e: Exception) {
            println("❌ Error in saveMessage: ${e.message}")
        }
    }

    private fun loadChatHistory(onComplete: (List<ChatMessage>) -> Unit) {
        val userId = auth.currentUser?.uid

        if (userId == null) {
            onComplete(emptyList())
            return
        }

        db.collection("messages")
            .whereEqualTo("userId", userId)
            .orderBy("timestamp")
            .get()
            .addOnSuccessListener { documents ->
                val messages = mutableListOf<ChatMessage>()
                for (document in documents) {
                    val message = document.getString("message") ?: ""
                    val isAI = document.getBoolean("isAI") ?: false
                    val timestamp = document.getLong("timestamp") ?: 0
                    messages.add(ChatMessage(message, isAI, timestamp))
                }
                onComplete(messages)
            }
            .addOnFailureListener {
                onComplete(emptyList())
            }
    }

    private fun clearChatHistory(onComplete: () -> Unit) {
        val userId = auth.currentUser?.uid ?: return

        db.collection("messages")
            .whereEqualTo("userId", userId)
            .get()
            .addOnSuccessListener { documents ->
                val batch = db.batch()
                documents.forEach { document ->
                    batch.delete(document.reference)
                }
                batch.commit().addOnCompleteListener {
                    onComplete()
                }
            }
    }

    private suspend fun sendMessageAsync(userMsg: String, settings: ChatSettings): String {
        return withContext(Dispatchers.IO) {
            try {
                val messagesArray = JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userMsg)
                    })
                }

                val json = JSONObject().apply {
                    put("model", settings.model)
                    put("messages", messagesArray)
                    put("max_tokens", settings.maxTokens)
                    put("temperature", settings.temperature)
                }

                val body = json.toString().toRequestBody("application/json".toMediaTypeOrNull())
                val request = Request.Builder()
                    .url("https://openrouter.ai/api/v1/chat/completions")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("HTTP-Referer", "https://yourapp.com")
                    .addHeader("X-Title", "AI Chat App")
                    .post(body)
                    .build()

                client.newCall(request).execute().use { response ->
                    val responseBody = response.body?.string()

                    if (!response.isSuccessful) {
                        return@withContext "API Error: ${response.code} - Check your OpenRouter key and credits"
                    }

                    if (responseBody == null) {
                        return@withContext "Error: Empty response from API"
                    }

                    try {
                        val respJson = JSONObject(responseBody)
                        val choices = respJson.getJSONArray("choices")
                        if (choices.length() > 0) {
                            val message = choices.getJSONObject(0).getJSONObject("message")
                            return@withContext message.getString("content").trim()
                        } else {
                            return@withContext "Error: No response choices available"
                        }
                    } catch (e: Exception) {
                        return@withContext "Error parsing response: ${e.message}"
                    }
                }
            } catch (e: Exception) {
                return@withContext "Network error: ${e.message}"
            }
        }
    }
}

@Composable
fun LoginScreen(
    email: String,
    password: String,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    error: String,
    isLoading: Boolean,
    onSignUp: () -> Unit,
    onLogin: () -> Unit
) {
    var isLoginMode by remember { mutableStateOf(true) }

    Card(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // App Icon
            Card(
                modifier = Modifier.size(80.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.SmartToy,
                        contentDescription = "App Icon",
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // Title
            Text(
                if (isLoginMode) "Welcome Back!" else "Create Account",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )

            Text(
                if (isLoginMode) "Sign in to continue chatting" else "Join our AI assistant community",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            Spacer(Modifier.height(32.dp))

            // Email field
            OutlinedTextField(
                value = email,
                onValueChange = onEmailChange,
                label = { Text("Email") },
                placeholder = { Text("Enter your email") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isLoading,
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(Modifier.height(16.dp))

            // Password field
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text("Password") },
                placeholder = { Text("Enter your password") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                enabled = !isLoading,
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(Modifier.height(24.dp))

            // Main action button
            Button(
                onClick = { if (isLoginMode) onLogin() else onSignUp() },
                enabled = !isLoading && email.isNotBlank() && password.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Please wait...", fontWeight = FontWeight.Medium)
                    }
                } else {
                    Text(if (isLoginMode) "Sign In" else "Create Account", fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.height(16.dp))

            // Toggle mode
            TextButton(
                onClick = { isLoginMode = !isLoginMode },
                enabled = !isLoading
            ) {
                Text(
                    if (isLoginMode) "Don't have an account? Sign up here"
                    else "Already have an account? Sign in here"
                )
            }

            // Error message
            if (error.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    messages: List<ChatMessage>,
    currentMessage: String,
    onMessageChange: (String) -> Unit,
    isSending: Boolean,
    isLoadingHistory: Boolean,
    settings: ChatSettings,
    onSendMessage: () -> Unit,
    onLogout: () -> Unit,
    onReloadHistory: () -> Unit,
    onClearHistory: () -> Unit,
    onShowSettings: () -> Unit
) {
    val listState = rememberLazyListState()
    var showMenu by remember { mutableStateOf(false) }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top bar
        TopAppBar(
            title = {
                Column {
                    Text(
                        "AI Assistant",
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${messages.size} messages",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f)
                    )
                }
            },
            actions = {
                IconButton(onClick = { showMenu = !showMenu }) {
                    Icon(Icons.Default.Settings, contentDescription = "Menu")
                }

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Refresh History") },
                        onClick = {
                            onReloadHistory()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Clear History") },
                        onClick = {
                            onClearHistory()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Delete, contentDescription = null)
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Settings") },
                        onClick = {
                            onShowSettings()
                            showMenu = false
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Settings, contentDescription = null)
                        }
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Logout") },
                        onClick = {
                            onLogout()
                            showMenu = false
                        }
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary
            )
        )

        // Loading indicator
        if (isLoadingHistory) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Loading chat history...",
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        // Empty state
        if (messages.isEmpty() && !isLoadingHistory) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier.padding(32.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.SmartToy,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Start a conversation!",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Ask me anything and I'll be happy to help.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
            }
        } else {
            // Messages list
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                items(messages) { message ->
                    MessageBubble(message = message)
                }

                if (isSending) {
                    item {
                        TypingIndicator()
                    }
                }
            }
        }

        // Message input
        MessageInput(
            message = currentMessage,
            onMessageChange = onMessageChange,
            onSend = onSendMessage,
            isSending = isSending
        )
    }
}

@Composable
fun MessageBubble(message: ChatMessage) {
    val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isAI) Arrangement.Start else Arrangement.End
    ) {
        if (message.isAI) {
            // AI message - left aligned
            Card(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .padding(start = 8.dp),
                shape = RoundedCornerShape(
                    topStart = 4.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 18.dp
                ),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Default.SmartToy,
                            contentDescription = "AI",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = message.message,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text(
                        text = timeFormat.format(Date(message.timestamp)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f),
                        modifier = Modifier.padding(start = 24.dp, top = 4.dp)
                    )
                }
            }
        } else {
            // User message - right aligned
            Card(
                modifier = Modifier
                    .widthIn(max = 280.dp)
                    .padding(end = 8.dp),
                shape = RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 4.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 18.dp
                ),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Column(
                    modifier = Modifier.padding(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = message.message,
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Default.Person,
                            contentDescription = "You",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Text(
                        text = timeFormat.format(Date(message.timestamp)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.7f),
                        modifier = Modifier.padding(end = 24.dp, top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun TypingIndicator() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        Card(
            modifier = Modifier.padding(start = 8.dp),
            shape = RoundedCornerShape(
                topStart = 4.dp,
                topEnd = 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp
            ),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            )
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.SmartToy,
                    contentDescription = "AI",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "AI is thinking...",
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun MessageInput(
    message: String,
    onMessageChange: (String) -> Unit,
    onSend: () -> Unit,
    isSending: Boolean
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = message,
                onValueChange = onMessageChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Type your message...") },
                shape = RoundedCornerShape(24.dp),
                enabled = !isSending,
                maxLines = 3
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onSend,
                enabled = message.isNotBlank() && !isSending,
                modifier = Modifier.size(48.dp)
            ) {
                if (isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        Icons.Default.Send,
                        contentDescription = "Send",
                        tint = if (message.isNotBlank() && !isSending)
                            MaterialTheme.colorScheme.primary
                        else
                            Color.Gray
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: ChatSettings,
    onSettingsChange: (ChatSettings) -> Unit,
    onBack: () -> Unit
) {
    val models = listOf(
        "openai/gpt-3.5-turbo" to "GPT-3.5 Turbo",
        "openai/gpt-4" to "GPT-4",
        "anthropic/claude-3-sonnet" to "Claude 3 Sonnet",
        "google/gemini-pro" to "Gemini Pro"
    )

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.Person, contentDescription = "Back")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary
            )
        )

        LazyColumn(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "AI Model",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))

                        var expanded by remember { mutableStateOf(false) }

                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = { expanded = !expanded }
                        ) {
                            OutlinedTextField(
                                value = models.find { it.first == settings.model }?.second ?: settings.model,
                                onValueChange = { },
                                readOnly = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            )

                            ExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false }
                            ) {
                                models.forEach { (modelId, modelName) ->
                                    DropdownMenuItem(
                                        text = { Text(modelName) },
                                        onClick = {
                                            onSettingsChange(settings.copy(model = modelId))
                                            expanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "Response Length",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Max tokens: ${settings.maxTokens}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))

                        Slider(
                            value = settings.maxTokens.toFloat(),
                            onValueChange = {
                                onSettingsChange(settings.copy(maxTokens = it.toInt()))
                            },
                            valueRange = 50f..500f,
                            steps = 17
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Short", style = MaterialTheme.typography.bodySmall)
                            Text("Long", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "Creativity Level",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Temperature: ${String.format("%.1f", settings.temperature)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))

                        Slider(
                            value = settings.temperature.toFloat(),
                            onValueChange = {
                                onSettingsChange(settings.copy(temperature = it.toDouble()))
                            },
                            valueRange = 0.1f..2.0f,
                            steps = 18
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Focused", style = MaterialTheme.typography.bodySmall)
                            Text("Creative", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "About",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "AI Chat Assistant v1.0\nPowered by OpenRouter API\n\nAdjust the settings above to customize your chat experience.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}