package com.dhananjaytech.messages.design.icon

import androidx.annotation.DrawableRes
import com.dhananjaytech.messages.design.R

/** SpendSense's coloured settings tiles. Their symbols are Material Symbols (Apache 2.0). */
enum class TileIcon(val key: String, @param:DrawableRes val image: Int) {
    About("about_spendsense", R.drawable.ic_tile_about_spendsense),
    AccountsCards("accounts_cards", R.drawable.ic_tile_accounts_cards),
    AppBackground("app_background", R.drawable.ic_tile_app_background),
    BackupFileExport("backup_file_export", R.drawable.ic_tile_backup_file_export),
    BackupFileImport("backup_file_import", R.drawable.ic_tile_backup_file_import),
    BackupRestore("backup_restore", R.drawable.ic_tile_backup_restore),
    CategoryIcons("category_icons", R.drawable.ic_tile_category_icons),
    ConnectGoogleDrive("connect_google_drive", R.drawable.ic_tile_connect_google_drive),
    Customise("customisation", R.drawable.ic_tile_customisation),
    DailyReminder("daily_reminder", R.drawable.ic_tile_daily_reminder),
    DeletedTransaction("deleted_transaction", R.drawable.ic_tile_deleted_transaction),
    DeveloperTools("developer_tools", R.drawable.ic_tile_developer_tools),
    Font("font", R.drawable.ic_tile_font),
    HomeLayout("home_layout", R.drawable.ic_tile_home_layout),
    ImportTransactions("import_transactions", R.drawable.ic_tile_import_transactions),
    LearningControls("learning_controls", R.drawable.ic_tile_learning_controls),
    MessagesPermission("messages_permission", R.drawable.ic_tile_messages_permission),
    NewSmsAlerts("new_sms_alerts", R.drawable.ic_tile_new_sms_alerts),
    NoSmsFound("no_sms_found", R.drawable.ic_tile_no_sms_found),
    Notifications("notifications", R.drawable.ic_tile_notifications),
    OfflineAi("offline_ai", R.drawable.ic_tile_offline_ai),
    PermissionDiagnostics("permission_diagnostics", R.drawable.ic_tile_permission_diagnostics),
    PrivacyLock("privacy_lock", R.drawable.ic_tile_privacy_lock),
    RestoreFromDrive("restore_from_drive", R.drawable.ic_tile_restore_from_drive),
    ReviewScan("review_scan", R.drawable.ic_tile_review_scan),
    SmsInbox("sms_inbox", R.drawable.ic_tile_sms_inbox),
    SmsNeedsReview("sms_needs_review", R.drawable.ic_tile_sms_needs_review),
    SubscriptionCalendar("subscription_calendar", R.drawable.ic_tile_subscription_calendar),
    SupportedBanks("supported_banks", R.drawable.ic_tile_supported_banks),
    SystemNotificationSettings("system_notification_settings", R.drawable.ic_tile_system_notification_settings),
    TabBarBlur("tab_bar_blur", R.drawable.ic_tile_tab_bar_blur),
    Theme("theme", R.drawable.ic_tile_theme),
    TransactionAlerts("transaction_alerts", R.drawable.ic_tile_transaction_alerts),
    TransactionRowStyle("transaction_row_style", R.drawable.ic_tile_transaction_row_style);

    companion object {
        private val keys = entries.associateBy { it.key }
        fun of(key: String?): TileIcon? = keys[key]
    }
}
