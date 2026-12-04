package com.fsck.k9.ui.settings.account

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.core.view.MenuHost
import androidx.core.view.MenuProvider
import androidx.lifecycle.Lifecycle
import androidx.preference.CheckBoxPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreference
import app.k9mail.feature.launcher.FeatureLauncherActivity
import app.k9mail.feature.launcher.FeatureLauncherTarget
import com.ciphermail.smime.api.util.SmimeApi
import com.fsck.k9.controller.MessagingController
import com.fsck.k9.crypto.OpenPgpApiHelper
import com.fsck.k9.fragment.ConfirmationDialogFragment
import com.fsck.k9.fragment.ConfirmationDialogFragment.ConfirmationDialogFragmentListener
import com.fsck.k9.notification.NotificationChannelManager
import com.fsck.k9.notification.NotificationChannelManager.ChannelType
import com.fsck.k9.notification.NotificationSettingsUpdater
import com.fsck.k9.ui.R
import com.fsck.k9.ui.base.extensions.withArguments
import com.fsck.k9.ui.endtoend.AutocryptKeyTransferActivity
import com.fsck.k9.ui.settings.onClick
import com.fsck.k9.ui.settings.oneTimeClickListener
import com.fsck.k9.ui.settings.remove
import com.fsck.k9.ui.settings.removeEntry
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.takisoft.preferencex.PreferenceFragmentCompat
import net.thunderbird.core.android.account.AccountDefaultsProvider.Companion.NO_OPENPGP_KEY
import net.thunderbird.core.android.account.LegacyAccount
import net.thunderbird.core.android.account.LegacyAccountManager
import net.thunderbird.core.common.provider.AppNameProvider
import net.thunderbird.feature.account.AccountId
import net.thunderbird.feature.account.AccountIdFactory
import net.thunderbird.feature.account.settings.api.BackgroundAccountRemover
import net.thunderbird.feature.mail.folder.FolderType
import net.thunderbird.feature.mail.folder.api.RemoteFolder
import net.thunderbird.legacy.logging.Log
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel
import org.koin.core.parameter.parametersOf
import org.openintents.openpgp.OpenPgpApiManager
import org.openintents.openpgp.util.OpenPgpKeyPreference
import org.openintents.openpgp.util.OpenPgpProviderUtil
import com.fsck.k9.ui.base.R as BaseR

class AccountSettingsFragment : PreferenceFragmentCompat(), ConfirmationDialogFragmentListener {
    private val viewModel: AccountSettingsViewModel by activityViewModel()
    private val dataStoreFactory: AccountSettingsDataStoreFactory by inject()
    private val openPgpApiManager: OpenPgpApiManager by inject { parametersOf(this) }
    private val messagingController: MessagingController by inject()
    private val accountRemover: BackgroundAccountRemover by inject()
    private val notificationChannelManager: NotificationChannelManager by inject()
    private val notificationSettingsUpdater: NotificationSettingsUpdater by inject()
    private val vibrator: Vibrator by inject()
    private val appNameProvider: AppNameProvider by inject()

    private val accountManager: LegacyAccountManager by inject()

    private lateinit var dataStore: AccountSettingsDataStore

    private var notificationSoundPreference: NotificationSoundPreference? = null
    private var notificationLightPreference: ListPreference? = null
    private var notificationVibrationPreference: VibrationPreference? = null

    private val launcherForActivityResult: ActivityResultLauncher<Intent> = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            closeAccountSettings()
            accountRemover.removeAccountAsync(accountId)
        }
    }

    private val accountId: AccountId by lazy {
        checkNotNull(
            arguments?.getString(ARG_ACCOUNT_UUID)?.let { AccountIdFactory.of(it) },
        ) { "$ARG_ACCOUNT_UUID == null" }
    }

    private var title: CharSequence? = null

    override fun onCreatePreferencesFix(savedInstanceState: Bundle?, rootKey: String?) {
        val account = getAccount()
        dataStore = dataStoreFactory.create(account)

        preferenceManager.preferenceDataStore = dataStore
        setPreferencesFromResource(R.xml.account_settings, rootKey)
        title = preferenceScreen.title

        initializeGeneralSettings()
        initializeReadingMail()
        initializeSyncAndNotifications()
        initializeFetchingMail()
        initializeSendingMail()
        initializeSearch()
        initializeIncomingServer()
        initializeOutgoingServer()
        initializeDeletePolicy(account.id)
        initializeExpungePolicy(account.id)
        initializeMessageAge(account.id)
        initializeAdvancedPushSettings(account.id)
        initializeCryptoSettings(account)
        initializeSmimeSettings()
        initializeFolderSettings(account.id)
        initializeNotifications(account)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        requireActivity().title = title
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val menuHost: MenuHost = requireActivity()
        menuHost.addMenuProvider(
            object : MenuProvider {
                override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                    menuInflater.inflate(R.menu.account_settings_option, menu)
                }

                override fun onMenuItemSelected(menuItem: MenuItem): Boolean {
                    return when (menuItem.itemId) {
                        R.id.delete_account -> {
                            onDeleteAccount()
                            true
                        }

                        else -> false
                    }
                }
            },
            viewLifecycleOwner,
            Lifecycle.State.RESUMED,
        )
    }

    override fun onResume() {
        super.onResume()
        // we might be returning from OpenPgpAppSelectDialog, make sure settings are up to date
        val account = getAccount()
        dataStore.refreshAccount(account)
        initializeCryptoSettings(account)
        // we might be returning from SmimeAppSelectDialog as well
        initializeSmimeSettings()

        // Don't update the notification preferences when resuming after the user has selected a new notification sound
        // via NotificationSoundPreference. Otherwise we race the background thread and might read data from the old
        // NotificationChannel, overwriting the notification sound with the previous value.
        notificationSoundPreference?.let { notificationSoundPreference ->
            if (notificationSoundPreference.receivedActivityResultJustNow) {
                notificationSoundPreference.receivedActivityResultJustNow = false
            } else {
                maybeUpdateNotificationPreferences(account)
            }
        }
    }

    private fun initializeGeneralSettings() {
        findPreference<Preference>(PREFERENCE_GENERAL)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountSettings(accountId),
            )
        }
    }

    private fun initializeReadingMail() {
        findPreference<Preference>(PREFERENCE_READING_MAIL)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountReadingMailSettings(accountId),
                launcher = launcherForActivityResult,
            )
        }
    }

    private fun initializeSyncAndNotifications() {
        findPreference<Preference>(PREFERENCE_SYNC_AND_NOTIFICATIONS)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountSyncAndNotifications(accountId),
                launcher = launcherForActivityResult,
            )
        }
    }

    private fun initializeFetchingMail() {
        findPreference<Preference>(PREFERENCE_FETCHING_MAIL)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountFetchingMailSettings(accountId),
                launcher = launcherForActivityResult,
            )
        }
    }

    private fun initializeSendingMail() {
        findPreference<Preference>(PREFERENCE_SENDING_MAIL)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountSendingMailSettings(accountId),
                launcher = launcherForActivityResult,
            )
        }
    }

    private fun initializeSearch() {
        findPreference<Preference>(PREFERENCE_SEARCH)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountSearchSettings(accountId),
                launcher = launcherForActivityResult,
            )
        }
    }

    private fun initializeIncomingServer() {
        findPreference<Preference>(PREFERENCE_INCOMING_SERVER)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountEditIncomingSettings(accountId),
            )
        }
    }

    private fun initializeOutgoingServer() {
        findPreference<Preference>(PREFERENCE_OUTGOING_SERVER)?.onClick {
            FeatureLauncherActivity.launch(
                context = requireActivity(),
                target = FeatureLauncherTarget.AccountEditOutgoingSettings(accountId),
            )
        }
    }

    private fun initializeDeletePolicy(accountId: AccountId) {
        (findPreference(PREFERENCE_DELETE_POLICY) as? ListPreference)?.apply {
            if (!messagingController.supportsFlags(accountId)) {
                removeEntry(DELETE_POLICY_MARK_AS_READ)
            }
        }
    }

    private fun initializeExpungePolicy(accountId: AccountId) {
        findPreference<Preference>(PREFERENCE_EXPUNGE_POLICY)?.apply {
            if (!messagingController.supportsExpunge(accountId)) {
                remove()
            }
        }
    }

    private fun initializeMessageAge(accountId: AccountId) {
        findPreference<Preference>(PREFERENCE_MESSAGE_AGE)?.apply {
            if (!messagingController.supportsSearchByDate(accountId)) {
                remove()
            }
        }
    }

    private fun initializeAdvancedPushSettings(accountId: AccountId) {
        if (!messagingController.isPushCapable(accountId)) {
            findPreference<Preference>(PREFERENCE_ADVANCED_PUSH_SETTINGS)?.remove()
        }
    }

    private fun initializeNotifications(account: LegacyAccount) {
        if (!vibrator.hasVibrator) {
            findPreference<Preference>(PREFERENCE_NOTIFICATION_VIBRATION)?.remove()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            findPreference<NotificationSoundPreference>(PREFERENCE_NOTIFICATION_SOUND)?.let { preference ->
                notificationSoundPreference = preference
            }

            findPreference<ListPreference>(PREFERENCE_NOTIFICATION_LIGHT)?.let { preference ->
                notificationLightPreference = preference
            }

            findPreference<VibrationPreference>(PREFERENCE_NOTIFICATION_VIBRATION)?.let { preference ->
                notificationVibrationPreference = preference
            }

            findPreference<NotificationsPreference>(PREFERENCE_NOTIFICATION_SETTINGS_MESSAGES)?.let {
                it.notificationChannelIdProvider = {
                    notificationChannelManager.getChannelIdFor(
                        account.id,
                        ChannelType.MESSAGES,
                        account.messagesNotificationChannelVersion,
                    )
                }
            }

            findPreference<NotificationsPreference>(PREFERENCE_NOTIFICATION_SETTINGS_MISCELLANEOUS)?.let {
                it.notificationChannelIdProvider = {
                    notificationChannelManager.getChannelIdFor(
                        account.id,
                        ChannelType.MISCELLANEOUS,
                        account.messagesNotificationChannelVersion,
                    )
                }
            }

            updateNotificationPreferences(account)
        } else {
            findPreference<PreferenceCategory>(PREFERENCE_NOTIFICATION_CHANNELS).remove()
        }
    }

    private fun maybeUpdateNotificationPreferences(account: LegacyAccount) {
        if (notificationSoundPreference != null ||
            notificationLightPreference != null ||
            notificationVibrationPreference != null
        ) {
            updateNotificationPreferences(account)
        }
    }

    @SuppressLint("NewApi")
    private fun updateNotificationPreferences(account: LegacyAccount) {
        val notificationSettings = notificationSettingsUpdater.updateNotificationSettings(account)
            ?: account.notificationSettings

        notificationSoundPreference?.setNotificationSound(notificationSettings.ringtone?.toUri())

        notificationLightPreference?.value = notificationSettings.light.name

        notificationVibrationPreference?.let { preference ->
            val notificationVibration = notificationSettings.vibration
            preference.setVibration(
                isVibrationEnabled = notificationVibration.isEnabled,
                vibratePattern = notificationVibration.pattern,
                vibrationTimes = notificationVibration.repeatCount,
            )
        }
    }

    private fun initializeCryptoSettings(account: LegacyAccount) {
        findPreference<Preference>(PREFERENCE_OPENPGP)?.let {
            configureCryptoPreferences(account)
        }
    }

    private fun configureCryptoPreferences(account: LegacyAccount) {
        var pgpProviderName: String? = null
        var pgpProvider = account.openPgpProvider
        val isPgpConfigured = pgpProvider != null

        if (isPgpConfigured) {
            pgpProviderName = getOpenPgpProviderName(pgpProvider)
            if (pgpProviderName == null) {
                Toast.makeText(
                    requireContext(),
                    R.string.account_settings_openpgp_missing,
                    Toast.LENGTH_LONG,
                ).show()

                pgpProvider = null
                removeOpenPgpProvider(account.id)
            }
        }

        configureEnablePgpSupport(account, isPgpConfigured, pgpProviderName)
        configurePgpKey(account, pgpProvider)
        configureAutocryptTransfer(account.id)
    }

    private fun getOpenPgpProviderName(pgpProvider: String?): String? {
        val packageManager = requireActivity().packageManager
        return OpenPgpProviderUtil.getOpenPgpProviderName(packageManager, pgpProvider)
    }

    private fun configureEnablePgpSupport(
        account: LegacyAccount,
        isPgpConfigured: Boolean,
        pgpProviderName: String?,
    ) {
        (findPreference<Preference>(PREFERENCE_OPENPGP_ENABLE) as SwitchPreference).apply {
            if (!isPgpConfigured) {
                isChecked = false
                setSummary(R.string.account_settings_crypto_summary_off)
                oneTimeClickListener(clickHandled = false) {
                    val context = requireContext().applicationContext
                    val openPgpProviderPackages = OpenPgpProviderUtil.getOpenPgpProviderPackages(context)
                    if (openPgpProviderPackages.size == 1) {
                        setOpenPgpProvider(account.id, openPgpProviderPackages[0])
                        configureCryptoPreferences(account)
                    } else {
                        summary = getString(R.string.account_settings_crypto_summary_config)
                        OpenPgpAppSelectDialog.startOpenPgpChooserActivity(requireActivity(), account)
                    }
                }
            } else {
                isChecked = true
                summary = getString(R.string.account_settings_crypto_summary_on, pgpProviderName)
                oneTimeClickListener {
                    removeOpenPgpProvider(account.id)
                    configureCryptoPreferences(account)
                }
            }
        }
    }

    private fun configurePgpKey(account: LegacyAccount, pgpProvider: String?) {
        (findPreference<Preference>(PREFERENCE_OPENPGP_KEY) as OpenPgpKeyPreference).apply {
            value = account.openPgpKey
            setOpenPgpProvider(openPgpApiManager, pgpProvider)
            setIntentSenderFragment(this@AccountSettingsFragment)
            setDefaultUserId(OpenPgpApiHelper.buildUserId(account.getIdentity(0)))
            setShowAutocryptHint(true)
        }
    }

    private fun configureAutocryptTransfer(accountId: AccountId) {
        findPreference<Preference>(PREFERENCE_AUTOCRYPT_TRANSFER)!!.onClick {
            val intent = AutocryptKeyTransferActivity.createIntent(requireContext(), accountId.toString())
            startActivity(intent)
        }
    }

    private fun initializeSmimeSettings() {
        findPreference<Preference>(PREFERENCE_SMIME)?.let {
            configureSmimePreferences()
        }
    }

    /**
     * Shows the S/MIME settings of the account as it is stored now. Call it again after every change: an account
     * object is a snapshot and does not follow later changes. The account is read from the account manager and not
     * with [getAccount], which returns the copy the view model loaded when the screen was opened.
     */
    private fun configureSmimePreferences() {
        var account = accountManager.findById(accountId) ?: return

        // S/MIME stays enabled even when the provider package is missing (so outgoing
        // mail is blocked at send time instead of being silently sent unencrypted).
        // If it's enabled but the bound provider is gone/unset and exactly one
        // provider is now installed, adopt it automatically (handles the
        // install-later and debug/release-package-swap cases).
        if (account.smimeEnabled && getSmimeProviderName(account.smimeProvider) == null) {
            val installed = getSmimeProviderPackages()
            if (installed.size == 1 && installed[0] != account.smimeProvider) {
                account = updateSmimeSettings { it.copy(smimeProvider = installed[0]) } ?: account
            }
        }

        configureEnableSmimeSupport(account)
        configureSmimeDefaults(account)
    }

    /**
     * Default Sign / Encrypt checkboxes, shown only while S/MIME is on. These are the
     * per-account defaults pre-selected for each new message (the composer also writes
     * the user's last choice back here).
     */
    private fun configureSmimeDefaults(account: LegacyAccount) {
        val signPref = findPreference<CheckBoxPreference>(PREFERENCE_SMIME_SIGN_DEFAULT)
        val encryptPref = findPreference<CheckBoxPreference>(PREFERENCE_SMIME_ENCRYPT_DEFAULT)

        signPref?.apply {
            isVisible = account.smimeEnabled
            // Invariant: encrypt implies sign (you can't encrypt without signing).
            isChecked = account.smimeSign || account.smimeEncrypt
            setOnPreferenceChangeListener { _, newValue ->
                val sign = newValue as Boolean
                // Not signing also means not encrypting
                updateSmimeSettings { it.copy(smimeSign = sign, smimeEncrypt = it.smimeEncrypt && sign) }
                if (!sign) {
                    encryptPref?.isChecked = false
                }
                true
            }
        }
        encryptPref?.apply {
            isVisible = account.smimeEnabled
            isChecked = account.smimeEncrypt
            setOnPreferenceChangeListener { _, newValue ->
                val encrypt = newValue as Boolean
                // Encrypting also means signing
                updateSmimeSettings { it.copy(smimeEncrypt = encrypt, smimeSign = it.smimeSign || encrypt) }
                if (encrypt) {
                    signPref?.isChecked = true
                }
                true
            }
        }
    }

    private fun getSmimeProviderName(smimeProvider: String?): String? {
        if (smimeProvider == null) return null
        return try {
            requireActivity().packageManager
                .getApplicationInfo(smimeProvider, 0)
                .loadLabel(requireActivity().packageManager)
                .toString()
        } catch (e: PackageManager.NameNotFoundException) {
            Log.d(TAG, e, "S/MIME provider package not installed: %s", smimeProvider)
            null
        }
    }

    private fun configureEnableSmimeSupport(account: LegacyAccount) {
        val providerName = getSmimeProviderName(account.smimeProvider)
        (findPreference<Preference>(PREFERENCE_SMIME_ENABLE) as SwitchPreference).apply {
            if (!account.smimeEnabled) {
                isChecked = false
                setSummary(R.string.account_settings_smime_summary_off)
                oneTimeClickListener(clickHandled = false) {
                    val smimeProviders = getSmimeProviderPackages()
                    when {
                        smimeProviders.size == 1 -> {
                            updateSmimeSettings { it.copy(smimeProvider = smimeProviders[0], smimeEnabled = true) }
                            configureSmimePreferences()
                        }
                        smimeProviders.size > 1 -> {
                            updateSmimeSettings { it.copy(smimeEnabled = true) }
                            summary = getString(R.string.account_settings_smime_summary_config)
                            SmimeAppSelectDialog.startSmimeChooserActivity(requireActivity(), account)
                        }
                        else -> {
                            // No provider installed: still turn S/MIME on so outgoing
                            // mail is blocked at send time (never silently unencrypted).
                            // Stay on this screen; just warn.
                            updateSmimeSettings { it.copy(smimeEnabled = true) }
                            configureSmimePreferences()
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle(R.string.account_settings_smime_no_provider_title)
                                .setMessage(R.string.account_settings_smime_no_provider_msg)
                                .setPositiveButton(android.R.string.ok, null)
                                .show()
                        }
                    }
                }
            } else {
                isChecked = true
                summary = if (providerName != null) {
                    getString(R.string.account_settings_smime_summary_on, providerName)
                } else {
                    getString(R.string.account_settings_smime_summary_missing_provider)
                }
                oneTimeClickListener {
                    updateSmimeSettings { it.copy(smimeEnabled = false, smimeProvider = null) }
                    configureSmimePreferences()
                }
            }
        }
    }

    private fun getSmimeProviderPackages(): List<String> {
        val intent = Intent(SmimeApi.SERVICE_INTENT)
        val resInfo = requireActivity().packageManager.queryIntentServices(intent, 0)
        return resInfo.mapNotNull { it.serviceInfo?.packageName }
    }

    /**
     * Changes the stored account and returns it as it is after the change, or null when the account is gone.
     */
    private fun updateSmimeSettings(transform: (LegacyAccount) -> LegacyAccount): LegacyAccount? {
        return accountManager.updateSync(accountId, transform)
    }

    private fun initializeFolderSettings(accountId: AccountId) {
        findPreference<Preference>(PREFERENCE_FOLDERS)?.let {
            if (!messagingController.supportsFolderSubscriptions(accountId)) {
                findPreference<Preference>(PREFERENCE_SUBSCRIBED_FOLDERS_ONLY).remove()
            }

            if (!messagingController.isMoveCapable(accountId)) {
                findPreference<Preference>(PREFERENCE_ARCHIVE_FOLDER).remove()
                findPreference<Preference>(PREFERENCE_DRAFTS_FOLDER).remove()
                findPreference<Preference>(PREFERENCE_SENT_FOLDER).remove()
                findPreference<Preference>(PREFERENCE_SPAM_FOLDER).remove()
                findPreference<Preference>(PREFERENCE_TRASH_FOLDER).remove()
            }

            loadFolders(accountId)
        }
    }

    private fun loadFolders(accountId: AccountId) {
        viewModel.getFolders(accountId).observe(this@AccountSettingsFragment) { remoteFolderInfo ->
            if (remoteFolderInfo != null) {
                setFolders(PREFERENCE_AUTO_SELECT_FOLDER, remoteFolderInfo.folders)
                setFolders(PREFERENCE_ARCHIVE_FOLDER, remoteFolderInfo, FolderType.ARCHIVE)
                setFolders(PREFERENCE_DRAFTS_FOLDER, remoteFolderInfo, FolderType.DRAFTS)
                setFolders(PREFERENCE_SENT_FOLDER, remoteFolderInfo, FolderType.SENT)
                setFolders(PREFERENCE_SPAM_FOLDER, remoteFolderInfo, FolderType.SPAM)
                setFolders(PREFERENCE_TRASH_FOLDER, remoteFolderInfo, FolderType.TRASH)
            }
        }
    }

    private fun setFolders(preferenceKey: String, folders: List<RemoteFolder>) {
        val folderListPreference = findPreference(preferenceKey) as? FolderListPreference ?: return
        folderListPreference.setFolders(folders)
    }

    private fun setFolders(preferenceKey: String, remoteFolderInfo: RemoteFolderInfo, type: FolderType?) {
        val folderListPreference = findPreference(preferenceKey) as? FolderListPreference ?: return

        val automaticFolder = remoteFolderInfo.automaticSpecialFolders[type]
        folderListPreference.setFolders(remoteFolderInfo.folders, automaticFolder)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val openPgpKeyPreference = findPreference(PREFERENCE_OPENPGP_KEY) as? OpenPgpKeyPreference
        if (openPgpKeyPreference?.handleOnActivityResult(requestCode, resultCode, data) == true) {
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun getAccount(): LegacyAccount {
        return viewModel.getAccountBlocking(accountId)
    }

    private fun onDeleteAccount() {
        val dialogFragment = ConfirmationDialogFragment.newInstance(
            DIALOG_DELETE_ACCOUNT,
            getString(R.string.account_delete_dlg_title),
            getString(R.string.account_delete_dlg_instructions_fmt, getAccount().profile.name, appNameProvider.appName),
            getString(BaseR.string.okay_action),
            getString(BaseR.string.cancel_action),
        )
        dialogFragment.setTargetFragment(this, REQUEST_DELETE_ACCOUNT)
        dialogFragment.show(requireFragmentManager(), TAG_DELETE_ACCOUNT_CONFIRMATION)
    }

    override fun doPositiveClick(dialogId: Int) {
        closeAccountSettings()
        accountRemover.removeAccountAsync(accountId)
    }

    override fun doNegativeClick(dialogId: Int) = Unit

    override fun dialogCancelled(dialogId: Int) = Unit

    private fun closeAccountSettings() {
        requireActivity().finish()
    }

    private fun setOpenPgpProvider(accountId: AccountId, openPgpProviderPackage: String) {
        accountManager.updateSync(accountId) { account -> account.copy(openPgpProvider = openPgpProviderPackage) }
    }

    private fun removeOpenPgpProvider(accountId: AccountId) {
        accountManager.updateSync(accountId) { account ->
            account.copy(
                openPgpProvider = null,
                openPgpKey = NO_OPENPGP_KEY,
            )
        }
    }

    companion object {
        internal const val PREFERENCE_OPENPGP = "openpgp"
        private const val ARG_ACCOUNT_UUID = "accountUuid"
        private const val PREFERENCE_GENERAL = "general"

        private const val PREFERENCE_READING_MAIL = "reading_mail"
        private const val PREFERENCE_SYNC_AND_NOTIFICATIONS = "sync_and_notifications"
        private const val PREFERENCE_FETCHING_MAIL = "fetching_mail"
        private const val PREFERENCE_SENDING_MAIL = "composing"
        private const val PREFERENCE_SEARCH = "search"
        private const val PREFERENCE_INCOMING_SERVER = "incoming"
        private const val PREFERENCE_OUTGOING_SERVER = "outgoing"
        private const val PREFERENCE_DELETE_POLICY = "delete_policy"
        private const val PREFERENCE_EXPUNGE_POLICY = "expunge_policy"
        private const val PREFERENCE_MESSAGE_AGE = "account_message_age"
        private const val PREFERENCE_ADVANCED_PUSH_SETTINGS = "push_advanced"
        private const val PREFERENCE_OPENPGP_ENABLE = "openpgp_provider"
        private const val PREFERENCE_OPENPGP_KEY = "openpgp_key"
        private const val PREFERENCE_AUTOCRYPT_TRANSFER = "autocrypt_transfer"
        private const val TAG = "AccountSettingsFragment"
        private const val PREFERENCE_SMIME = "smime"
        private const val PREFERENCE_SMIME_ENABLE = "smime_provider"
        private const val PREFERENCE_SMIME_SIGN_DEFAULT = "smime_sign_default"
        private const val PREFERENCE_SMIME_ENCRYPT_DEFAULT = "smime_encrypt_default"
        private const val PREFERENCE_AUTO_SELECT_FOLDER = "auto_select_folder"
        private const val PREFERENCE_SUBSCRIBED_FOLDERS_ONLY = "subscribed_folders_only"
        private const val PREFERENCE_ARCHIVE_FOLDER = "archive_folder"
        private const val PREFERENCE_DRAFTS_FOLDER = "drafts_folder"
        private const val PREFERENCE_SENT_FOLDER = "sent_folder"
        private const val PREFERENCE_SPAM_FOLDER = "spam_folder"
        private const val PREFERENCE_TRASH_FOLDER = "trash_folder"
        private const val PREFERENCE_NOTIFICATION_SOUND = "account_ringtone"
        private const val PREFERENCE_NOTIFICATION_LIGHT = "notification_light"
        private const val PREFERENCE_NOTIFICATION_VIBRATION = "account_combined_vibration"
        private const val PREFERENCE_NOTIFICATION_CHANNELS = "notification_channels"
        private const val PREFERENCE_NOTIFICATION_SETTINGS_MESSAGES = "open_notification_settings_messages"
        private const val PREFERENCE_NOTIFICATION_SETTINGS_MISCELLANEOUS = "open_notification_settings_miscellaneous"
        private const val DELETE_POLICY_MARK_AS_READ = "MARK_AS_READ"

        private const val DIALOG_DELETE_ACCOUNT = 1
        private const val REQUEST_DELETE_ACCOUNT = 1
        private const val TAG_DELETE_ACCOUNT_CONFIRMATION = "delete_account_confirmation"

        /* TODO:
            External access required for new notifications, will change over as we migrate
            As part of #9301, including tickets #11722, #11723, and #11724, these will be migrated
            to Jetpack compose and MVI. They're public here as a temporary measure to allow launching
            of these legacy settings via newer settings pages.
         */
        const val PREFERENCE_NOTIFICATION_STYLE = "notifications"
        const val PREFERENCE_FOLDERS = "folders"

        fun create(accountUuid: String, rootKey: String?) = AccountSettingsFragment().withArguments {
            putString(ARG_ACCOUNT_UUID, accountUuid)
            putString(ARG_PREFERENCE_ROOT, rootKey)
        }
    }
}
