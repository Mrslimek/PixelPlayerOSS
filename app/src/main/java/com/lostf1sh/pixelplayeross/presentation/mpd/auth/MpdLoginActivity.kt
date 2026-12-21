package com.lostf1sh.pixelplayeross.presentation.mpd.auth

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.mpd.model.MpdCredentials
import com.lostf1sh.pixelplayeross.data.preferences.InterfaceAppearance
import com.lostf1sh.pixelplayeross.data.preferences.ThemePreferencesRepository
import com.lostf1sh.pixelplayeross.ui.theme.PixelPlayerTheme
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape

@AndroidEntryPoint
class MpdLoginActivity : ComponentActivity() {
    @Inject
    lateinit var themePreferencesRepository: ThemePreferencesRepository

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.lostf1sh.pixelplayeross.utils.AppLocaleManager.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance by themePreferencesRepository.interfaceAppearanceFlow.collectAsStateWithLifecycle(initialValue = InterfaceAppearance())
            PixelPlayerTheme(interfaceAppearance = appearance) {
                MpdLoginScreen(onClose = { finish() })
            }
        }
    }
}

private data class PendingMpdLogin(
    val host: String,
    val port: Int,
    val password: String,
    val streamPort: Int,
    val streamPath: String
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MpdLoginScreen(
    viewModel: MpdLoginViewModel = hiltViewModel(),
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val loginState by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusManager = LocalFocusManager.current

    val saved = viewModel.savedCredentials
    var host by remember { mutableStateOf(saved?.host ?: "") }
    var port by remember { mutableStateOf((saved?.port ?: MpdCredentials.DEFAULT_PORT).toString()) }
    var password by remember { mutableStateOf(saved?.password ?: "") }
    var passwordVisible by remember { mutableStateOf(false) }
    var streamPort by remember {
        mutableStateOf((saved?.streamPort ?: MpdCredentials.DEFAULT_STREAM_PORT).toString())
    }
    var streamPath by remember { mutableStateOf(saved?.streamPath ?: MpdCredentials.DEFAULT_STREAM_PATH) }
    var pendingLogin by remember { mutableStateOf<PendingMpdLogin?>(null) }
    var localNetworkPermissionDenied by remember { mutableStateOf(false) }

    fun submitLogin(pending: PendingMpdLogin) {
        viewModel.login(
            host = pending.host,
            port = pending.port,
            password = pending.password,
            streamPort = pending.streamPort,
            streamPath = pending.streamPath
        )
    }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val pending = pendingLogin
        pendingLogin = null
        if (granted && pending != null) {
            submitLogin(pending)
        } else if (!granted) {
            localNetworkPermissionDenied = true
        }
    }

    LaunchedEffect(localNetworkPermissionDenied) {
        if (localNetworkPermissionDenied) {
            snackbarHostState.showSnackbar(
                context.getString(R.string.auth_local_network_permission_denied)
            )
            localNetworkPermissionDenied = false
        }
    }

    LaunchedEffect(loginState) {
        when (val state = loginState) {
            is MpdLoginState.Success -> {
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_welcome_user, state.host),
                    Toast.LENGTH_SHORT
                ).show()
                onClose()
            }
            is MpdLoginState.Error -> {
                snackbarHostState.showSnackbar(state.message)
                viewModel.clearError()
            }
            else -> Unit
        }
    }

    val isLoading = loginState is MpdLoginState.Loading
    val inputShape = AbsoluteSmoothCornerShape(18.dp, 60)
    val connect = {
        focusManager.clearFocus()
        val pending = PendingMpdLogin(
            host = host,
            port = port.toIntOrNull() ?: MpdCredentials.DEFAULT_PORT,
            password = password,
            streamPort = streamPort.toIntOrNull() ?: MpdCredentials.DEFAULT_STREAM_PORT,
            streamPath = streamPath
        )
        val credentials = MpdCredentials(
            host = pending.host,
            port = pending.port,
            password = pending.password,
            streamPort = pending.streamPort,
            streamPath = pending.streamPath
        )
        val permissionMissing = Build.VERSION.SDK_INT >= 37 &&
            credentials.requiresLocalNetworkAccess &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_LOCAL_NETWORK
            ) != PackageManager.PERMISSION_GRANTED

        if (permissionMissing) {
            pendingLogin = pending
            localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        } else {
            submitLogin(pending)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.auth_mpd_title),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    FilledIconButton(
                        modifier = Modifier.padding(start = 6.dp),
                        onClick = onClose,
                        enabled = !isLoading,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.auth_cd_back)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                shape = CircleShape,
                color = Color.White,
                modifier = Modifier.size(64.dp),
                tonalElevation = 2.dp,
                shadowElevation = 2.dp
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_mpd),
                        contentDescription = stringResource(R.string.cd_mpd_logo),
                        tint = Color.Unspecified,
                        modifier = Modifier.size(36.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.auth_mpd_title),
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = stringResource(R.string.auth_mpd_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(24.dp))

            Card(
                shape = AbsoluteSmoothCornerShape(20.dp, 60),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.auth_mpd_info_card),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = RoundedSans
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = AbsoluteSmoothCornerShape(28.dp, 60),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = stringResource(R.string.auth_connection_details),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = stringResource(R.string.auth_connection_details_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = RoundedSans,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    ExpressiveMpdLoginField(
                        value = host,
                        onValueChange = { host = it },
                        label = stringResource(R.string.auth_server_url),
                        placeholder = stringResource(R.string.auth_mpd_host_placeholder),
                        supportingText = stringResource(R.string.auth_mpd_host_hint),
                        leadingIcon = Icons.Rounded.CloudQueue,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        shape = inputShape
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ExpressiveMpdLoginField(
                        value = port,
                        onValueChange = { port = it.filter(Char::isDigit) },
                        label = stringResource(R.string.auth_mpd_port_label),
                        placeholder = MpdCredentials.DEFAULT_PORT.toString(),
                        supportingText = null,
                        leadingIcon = Icons.Rounded.CloudQueue,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        shape = inputShape
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ExpressiveMpdLoginField(
                        value = password,
                        onValueChange = { password = it },
                        label = stringResource(R.string.auth_password),
                        placeholder = stringResource(R.string.auth_password_placeholder),
                        supportingText = stringResource(R.string.auth_mpd_password_hint),
                        leadingIcon = Icons.Rounded.Lock,
                        enabled = !isLoading,
                        visualTransformation = if (passwordVisible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        trailingContent = {
                            IconButton(
                                onClick = { passwordVisible = !passwordVisible },
                                enabled = !isLoading
                            ) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = stringResource(
                                        if (passwordVisible) R.string.auth_hide_password else R.string.auth_show_password
                                    )
                                )
                            }
                        },
                        shape = inputShape
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ExpressiveMpdLoginField(
                        value = streamPort,
                        onValueChange = { streamPort = it.filter(Char::isDigit) },
                        label = stringResource(R.string.auth_mpd_stream_port_label),
                        placeholder = MpdCredentials.DEFAULT_STREAM_PORT.toString(),
                        supportingText = null,
                        leadingIcon = Icons.Rounded.CloudQueue,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        ),
                        shape = inputShape
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    ExpressiveMpdLoginField(
                        value = streamPath,
                        onValueChange = { streamPath = it },
                        label = stringResource(R.string.auth_mpd_stream_path_label),
                        placeholder = MpdCredentials.DEFAULT_STREAM_PATH,
                        supportingText = null,
                        leadingIcon = Icons.Rounded.CloudQueue,
                        enabled = !isLoading,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (host.isNotBlank()) {
                                    connect()
                                }
                            }
                        ),
                        shape = inputShape
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = connect,
                enabled = !isLoading && host.isNotBlank(),
                shape = AbsoluteSmoothCornerShape(18.dp, 60),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                if (isLoading) {
                    LoadingIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.auth_connecting), fontFamily = RoundedSans)
                } else {
                    Text(stringResource(R.string.auth_connect), fontFamily = RoundedSans, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.auth_mpd_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = RoundedSans
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ExpressiveMpdLoginField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    supportingText: String?,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailingContent: @Composable (() -> Unit)? = null,
    shape: AbsoluteSmoothCornerShape
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = shape,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = RoundedSans),
        label = {
            Text(text = label, fontFamily = RoundedSans)
        },
        placeholder = {
            Text(text = placeholder, fontFamily = RoundedSans)
        },
        supportingText = supportingText?.let {
            {
                Text(text = it, fontFamily = RoundedSans)
            }
        },
        leadingIcon = {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        trailingIcon = trailingContent,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent
        )
    )
}
