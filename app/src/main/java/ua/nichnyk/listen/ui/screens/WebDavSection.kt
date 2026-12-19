package ua.nichnyk.listen.ui.screens

import androidx.compose.foundation.layout.ColumnScope
import ua.nichnyk.listen.data.UserSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import ua.nichnyk.listen.ui.theme.Spacing
import ua.nichnyk.listen.R

/**
 * Блок «Хмарна синхронізація (WebDAV)» налаштувань. Форма живе у власному стані й
 * записується лише кнопкою «Зберегти»; результати запитів показуються в [snack].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.WebDavSection(
    vm: SettingsViewModel,
    s: UserSettings,
    snack: SnackbarHostState,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Text(stringResource(R.string.section_cloud), style = MaterialTheme.typography.headlineSmall)
    Spacer(Modifier.height(Spacing.xs))
    Text(
        stringResource(R.string.cloud_desc),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(Spacing.m))

    // Форма живе у власному стані й записується лише кнопкою «Зберегти».
    // Раніше поле було привʼязане до потоку налаштувань і зберігалося на кожен
    // символ: асинхронна емісія з попереднім значенням відкочувала введений текст,
    // а server.trim() не давав ввести навіть пробіл.
    var davServer by remember { mutableStateOf("") }
    var davUser by remember { mutableStateOf("") }
    var davPass by remember { mutableStateOf("") }
    var davSavedPass by remember { mutableStateOf("") }
    var davLoaded by remember { mutableStateOf(false) }
    var davLoading by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        davServer = s.webDavServer
        davUser = s.webDavUser
        davPass = vm.loadWebDavPassword()
        davSavedPass = davPass
        davLoaded = true
    }

    // Пароль теж рахується зміною: доти можна було виправити лише його,
    // піти з екрана — і не побачити жодного попередження про незбережене.
    val dirty = davLoaded &&
        (davServer != s.webDavServer || davUser != s.webDavUser || davPass != davSavedPass)

    OutlinedTextField(
        value = davServer,
        onValueChange = { davServer = it },
        label = { Text(stringResource(R.string.webdav_server)) },
        placeholder = { Text("https://cloud.example.com/remote.php/dav/files/user/") },
        singleLine = true,
        enabled = davLoaded,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(Spacing.s))
    // Одне під одним: у півширини підпис «Username»/«Password» при великому шрифті обрізався
    // («Usernam|e»), а повна ширина вміщає його завжди.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        OutlinedTextField(
            value = davUser,
            onValueChange = { davUser = it },
            label = { Text(stringResource(R.string.webdav_username)) },
            singleLine = true,
            enabled = davLoaded,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = davPass,
            onValueChange = { davPass = it },
            label = { Text(stringResource(R.string.webdav_password)) },
            singleLine = true,
            enabled = davLoaded,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Text(
        stringResource(R.string.webdav_password_hint),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.xxs),
    )

    if (!s.secretsEncrypted) {
        Spacer(Modifier.height(Spacing.s))
        Text(
            stringResource(R.string.webdav_insecure_storage),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (s.webDavAuthFailed) {
        Spacer(Modifier.height(Spacing.s))
        Text(
            stringResource(R.string.webdav_auth_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    val savedMsg = stringResource(R.string.webdav_saved)
    Spacer(Modifier.height(Spacing.m))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
            onClick = {
                davServer = davServer.trim()
                davUser = davUser.trim()
                vm.saveWebDav(davServer, davUser, davPass, s.webDavAutoSync)
                davSavedPass = davPass
                scope.launch { snack.showSnackbar(savedMsg) }
            },
            enabled = davLoaded,
        ) { Text(stringResource(R.string.webdav_save_btn)) }
        if (dirty) {
            Spacer(Modifier.width(Spacing.s))
            Text(
                stringResource(R.string.webdav_unsaved),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    Spacer(Modifier.height(Spacing.m))

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.webdav_auto_sync), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.webdav_auto_sync_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = s.webDavAutoSync,
            onCheckedChange = { vm.setWebDavAutoSync(it) },
        )
    }

    if (s.webDavLastSyncTime > 0L) {
        // LocalLocale, а не Locale.getDefault(): друге не є спостережуваним
        // станом, тож дата лишалася б відформатованою старою мовою, доки
        // екран не перестворять. Мова тут перемикається на сусідньому
        // екрані налаштувань, тобто випадок не гіпотетичний.
        val syncFmt = java.text.SimpleDateFormat(
            "d MMM, HH:mm",
            androidx.compose.ui.platform.LocalLocale.current.platformLocale,
        )
        Text(
            stringResource(R.string.webdav_last_sync, syncFmt.format(java.util.Date(s.webDavLastSyncTime))),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = Spacing.xxs),
        )
    }

    val testSuccessMsg = stringResource(R.string.webdav_test_success)
    val testFailMsg = stringResource(R.string.webdav_test_failed)
    val uploadSuccessMsg = stringResource(R.string.webdav_upload_success)
    val uploadFailMsg = stringResource(R.string.webdav_upload_failed)
    val downloadSuccessMsg = stringResource(R.string.webdav_download_success)
    val downloadFailMsg = stringResource(R.string.webdav_download_failed)

    // Спільний обробник: заблокувати кнопки, виконати запит, показати результат.
    // try/finally і зовнішній runCatching: syncUploadWebDav готує бекап ще до
    // того, як з'явиться Result, тож виняток звідти пролітав повз обидві гілки —
    // davLoading лишався true, і всі три кнопки блокувалися до перестворення екрана.
    fun runDav(failPrefix: String, okMsg: String, call: suspend () -> Result<Unit>) {
        if (davServer.isBlank() || davLoading) return
        scope.launch {
            davLoading = true
            val res = try {
                call()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                davLoading = false
            }
            res.onSuccess { snack.showSnackbar(okMsg) }
                .onFailure { snack.showSnackbar("$failPrefix: ${context.webDavMessage(it)}") }
        }
    }

    Spacer(Modifier.height(Spacing.m))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        OutlinedButton(
            onClick = { runDav(testFailMsg, testSuccessMsg) { vm.testWebDav(davServer, davUser, davPass) } },
            enabled = !davLoading && davServer.isNotBlank(),
        ) {
            Text(stringResource(R.string.webdav_test_btn))
        }

        FilledTonalButton(
            onClick = { runDav(uploadFailMsg, uploadSuccessMsg) { vm.syncUploadWebDav(davServer, davUser, davPass) } },
            enabled = !davLoading && davServer.isNotBlank(),
        ) {
            Icon(Icons.Outlined.CloudUpload, contentDescription = null)
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.webdav_upload_btn))
        }

        OutlinedButton(
            onClick = { runDav(downloadFailMsg, downloadSuccessMsg) { vm.syncDownloadWebDav(davServer, davUser, davPass) } },
            enabled = !davLoading && davServer.isNotBlank(),
        ) {
            Icon(Icons.Outlined.CloudDownload, contentDescription = null)
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.webdav_download_btn))
        }
    }
}
