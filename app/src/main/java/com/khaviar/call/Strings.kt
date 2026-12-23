package com.khaviar.call

enum class Lang(val code: String, val isRtl: Boolean) {
    FA("fa", true),
    EN("en", false);

    companion object {
        fun from(code: String?): Lang = if (code == "en") EN else FA
    }
}

/** All user-facing copy, in Persian and English. */
class Strings(val lang: Lang) {
    private fun t(fa: String, en: String): String = if (lang == Lang.FA) fa else en

    private fun faDigits(value: Int): String {
        if (lang != Lang.FA) return value.toString()
        val digits = "۰۱۲۳۴۵۶۷۸۹"
        return value.toString().map { digits[it - '0'] }.joinToString("")
    }

    val appName = t("خاویار کال", "Khaviar Call")
    val tagline = t("تماس صوتی دوطرفه روی اینترنت", "Two-way voice calls over the internet")
    val versionLabel = t("نسخهٔ ۱٫۳٫۰", "Version 1.3.0")

    // ---------------------------------------------------------------- login
    val loginTitle = t("ورود به خاویار کال", "Join Khaviar Call")
    val loginSubtitle = t(
        "یک نام کاربری یکتا انتخاب کن تا دیگران بتوانند پیدایت کنند و با تو تماس بگیرند.",
        "Pick a unique username so others can find you and call you."
    )
    val usernameLabel = t("نام کاربری یکتا", "Unique username")
    val usernameHint = t("مثلاً ali_2026", "e.g. ali_2026")
    val usernameHelp = t(
        "۳ تا ۲۰ حرف انگلیسی کوچک، عدد یا _؛ برای همیشه مال تو می‌ماند.",
        "3–20 lowercase English letters, digits, or _; stays yours."
    )
    val displayNameLabel = t("نام نمایشی (اختیاری)", "Display name (optional)")
    val displayNameHint = t("مثلاً علی توستی", "e.g. Ali Toosi")
    val displayNameHelp = t(
        "در فهرست آنلاین‌ها و صفحهٔ تماس نمایش داده می‌شود.",
        "Shown in the online list and on calls."
    )
    val loginButton = t("ورود و آنلاین شدن", "Join and go online")
    val checkingUsername = t("در حال بررسی نام کاربری…", "Checking username…")
    val loginFootnoteRelay = t(
        "تماس‌ها از طریق رلهٔ اینترنتی برقرار می‌شوند؛ برنامه باید باز باشد تا تماس دریافت شود.",
        "Calls go through an internet relay; keep the app open to receive calls."
    )
    val loginFootnotePrivacy = t(
        "صدا از یک رلهٔ عمومی عبور می‌کند؛ برای تماس‌های حساس استفاده نکن.",
        "Voice passes through a public relay; don’t use it for sensitive calls."
    )

    // ------------------------------------------------------------ connection
    val relayConnected = t("رله متصل است", "Relay connected")
    val relayConnecting = t("در حال اتصال به رله…", "Connecting to relay…")
    val relayReconnecting = t("اتصال قطع شد؛ تلاش دوباره…", "Connection lost; retrying…")
    val relayDisconnected = t("اتصال به رله قطع است", "Relay disconnected")
    val relayShortOnline = t("متصل", "Online")
    val relayShortConnecting = t("در حال اتصال…", "Connecting…")
    val relayShortReconnecting = t("تلاش دوباره…", "Reconnecting…")
    val relayShortOffline = t("آفلاین", "Offline")

    fun shortConnection(state: BrokerState): String = when (state) {
        BrokerState.CONNECTED -> relayShortOnline
        BrokerState.CONNECTING -> relayShortConnecting
        BrokerState.RECONNECTING -> relayShortReconnecting
        BrokerState.DISCONNECTED -> relayShortOffline
    }

    // ----------------------------------------------------------------- home
    val usersTitle = t("کاربران آنلاین", "Online users")
    val searchPlaceholder = t("جست‌وجوی نام کاربری یا نام…", "Search username or name…")
    val searchClear = t("پاک‌کردن جست‌وجو", "Clear search")
    val noUsersTitle = t("فعلاً کسی آنلاین نیست", "No one else is online yet")
    val noUsersBody = t(
        "هرکس برنامه را باز کند و وارد شود، همین‌جا نمایش داده می‌شود.",
        "Anyone who opens the app and joins will appear right here."
    )
    val noSearchTitle = t("کاربری پیدا نشد", "No user found")
    val noSearchBody = t(
        "املای نام کاربری را بررسی کن یا فهرست را تازه‌سازی کن.",
        "Check the spelling or refresh the list."
    )
    val refresh = t("تازه‌سازی فهرست", "Refresh list")
    val call = t("تماس", "Call")
    val callUser = t("تماس با این کاربر", "Call this user")
    val profileDesc = t("حساب کاربری", "Account")
    val micNotice = t(
        "برای تماس صوتی، اجازهٔ میکروفون لازم است.",
        "Microphone permission is needed for voice calls."
    )
    val youAreOnline = t("تو آنلاینی", "You are online")

    fun onlineCount(count: Int): String = if (lang == Lang.FA) {
        when (count) {
            0 -> "فقط تو آنلاین هستی"
            1 -> "۱ نفر دیگر آنلاین است"
            else -> "${faDigits(count)} نفر دیگر آنلاین هستند"
        }
    } else {
        when (count) {
            0 -> "Only you are online"
            1 -> "1 other person is online"
            else -> "$count other people are online"
        }
    }

    // -------------------------------------------------------------- profile
    val profileTitle = t("حساب من", "My account")
    val accountUsername = t("نام کاربری", "Username")
    val accountDisplayName = t("نام نمایشی", "Display name")
    val languageLabel = t("زبان", "Language")
    val logout = t("خروج از حساب", "Sign out")
    val logoutTitle = t("از حساب خارج می‌شوی؟", "Sign out?")
    val cancel = t("انصراف", "Cancel")
    val close = t("بستن", "Close")
    val confirmLogout = t("خروج", "Sign out")

    fun logoutBody(username: String): String = t(
        "نام کاربری @$username برای همین دستگاه محفوظ می‌ماند و بعداً می‌توانی دوباره وارد شوی.",
        "The username @$username stays reserved for this device, and you can sign back in later."
    )

    fun profileReserved(username: String): String = t(
        "نام کاربری @$username به همین نصب از برنامه تعلق دارد.",
        "The username @$username belongs to this installation of the app."
    )

    // ------------------------------------------------------------------ about
    val about = t("درباره ما", "About us")
    val aboutTitle = t("درباره ما", "About us")
    val aboutBody = t(
        "خاویار کال یک اپلیکیشن اندروید برای تماس صوتی دوطرفه و گروهی روی اینترنت است؛ بدون شمارهٔ تلفن و بدون سرور خصوصی. این برنامه رایگان و برای استفادهٔ شخصی و آموزشی ارائه شده است.",
        "Khaviar Call is an Android app for two-way and group voice calls over the internet — no phone number and no private server. It is free and provided for personal and educational use."
    )
    val aboutDeveloperLabel = t("برنامه‌نویس", "Developer")
    val aboutEmailHint = t(
        "برای پیشنهاد، گزارش خطا یا همکاری روی ایمیل بزن (یا آدرس را کپی کن).",
        "Tap the email to send feedback or bug reports, or copy the address."
    )
    val aboutCopyEmail = t("کپی ایمیل", "Copy email")
    val aboutEmailCopied = t("ایمیل کپی شد", "Email copied")
    val aboutNoEmailApp = t(
        "برنامهٔ ایمیل روی دستگاه پیدا نشد؛ آدرس را کپی کن.",
        "No email app found; copy the address instead."
    )

    // ---------------------------------------------------------------- calls
    val incomingCallTitle = t("تماس ورودی", "Incoming call")
    val outgoingCallTitle = t("در حال تماس…", "Calling…")
    val outgoingCallHint = t("در انتظار پاسخ…", "Waiting for an answer…")
    val connectedTitle = t("در حال صحبت", "On call")
    val accept = t("پاسخ", "Accept")
    val decline = t("رد تماس", "Decline")
    val endCall = t("پایان تماس", "End call")
    val mute = t("بی‌صدا", "Mute")
    val unmute = t("باصدا", "Unmute")
    val speaker = t("بلندگو", "Speaker")
    val muteDesc = t("قطع یا وصل میکروفون", "Mute or unmute microphone")
    val speakerDesc = t("پخش صدا از بلندگو یا گوشی", "Play sound on speaker or earpiece")
    val callEnded = t("تماس پایان یافت", "Call ended")
    val callingTimerHint = t(
        "صدا مستقیماً بین دستگاه‌ها با WebRTC (DTLS-SRTP) منتقل می‌شود؛ TURN غیرفعال است.",
        "Audio goes directly between devices over WebRTC (DTLS-SRTP); TURN is disabled."
    )

    fun incomingSubtitle(name: String): String = t(
        "$name در حال تماس با توست",
        "$name is calling you"
    )

    fun inCallWith(name: String): String = t(
        "تماس با $name",
        "Call with $name"
    )

    fun speakerStateOn(): String = t("بلندگو روشن", "Speaker on")
    fun speakerStateOff(): String = t("گوشی", "Earpiece")

    // ----------------------------------------------------------- WebRTC media
    val webrtcConnecting = t("در حال اتصال مستقیم WebRTC…", "Connecting directly over WebRTC…")
    val webrtcReconnecting = t("اتصال مستقیم قطع شد؛ تلاش مجدد…", "Direct connection lost; reconnecting…")
    val webrtcConnectedHint = t("WebRTC مستقیم • DTLS-SRTP • Opus • بدون TURN", "Direct WebRTC • DTLS-SRTP • Opus • no TURN")

    fun webrtcPath(path: String?): String = t(
        "مسیر مستقیم: ${path ?: "—"}",
        "Direct path: ${path ?: "—"}"
    )

    fun mediaError(code: String?): String = when (code) {
        "STUN_UNREACHABLE" -> t(
            "سرور STUN در دسترس نیست؛ اتصال مستقیم ممکن نشد.",
            "STUN server is unreachable; direct connection failed."
        )
        "ICE_FAILED" -> t(
            "اتصال مستقیم ICE برقرار نشد.",
            "ICE direct connection failed."
        )
        "NETWORK_RESTRICTED" -> t(
            "شبکهٔ فعلی اجازهٔ اتصال مستقیم را نمی‌دهد.",
            "The current network blocks a direct connection."
        )
        "PEER_UNREACHABLE" -> t(
            "طرف تماس از این شبکه در دسترس نیست.",
            "The other side is unreachable from this network."
        )
        "SIGNALING_TIMEOUT" -> t(
            "تبادل پیام‌های تماس به پایان نرسید.",
            "Call signaling timed out."
        )
        "DIRECT_CONNECTION_FAILED" -> t(
            "اتصال مستقیم برقرار نشد (TURN غیرفعال است).",
            "Direct connection failed (TURN is disabled)."
        )
        else -> t("اتصال مستقیم برقرار نشد.", "Direct connection failed.")
    }

    // ---------------------------------------------------------- group calls
    val groupCall = t("تماس گروهی", "Group call")
    val groupCallIconDesc = t("ساخت تماس گروهی", "Start a group call")
    val groupIncomingTitle = t("دعوت به تماس گروهی", "Group call invite")
    val groupOutgoingTitle = t("در حال تماس گروهی…", "Starting group call…")
    val groupCallEnded = t("تماس گروهی پایان یافت", "Group call ended")
    val groupNeedTwo = t(
        "برای تماس گروهی حداقل دو نفر را انتخاب کن.",
        "Select at least two people for a group call."
    )
    val groupHost = t("میزبان", "Host")
    val you = t("تو", "You")

    fun selectedCount(count: Int): String = t(
        "${faDigits(count)} نفر انتخاب شده",
        "$count selected"
    )

    fun startGroupCall(count: Int): String = t(
        "شروع تماس گروهی با ${faDigits(count)} نفر",
        "Start group call with $count"
    )

    fun groupMemberCount(count: Int): String = t(
        "${faDigits(count)} عضو",
        if (count == 1) "1 member" else "$count members"
    )

    fun groupRingingCount(count: Int): String = t(
        "در انتظار پاسخ ${faDigits(count)} نفر…",
        if (count == 1) "Waiting for 1 person to answer…" else "Waiting for $count people to answer…"
    )

    fun groupConnectedCount(count: Int): String = t(
        "${faDigits(count)} نفر در تماس",
        if (count == 1) "1 person in this call" else "$count people in this call"
    )

    fun groupInviteSubtitle(name: String): String = t(
        "$name تو را به یک تماس گروهی دعوت کرده است",
        "$name invited you to a group call"
    )

    fun memberState(state: GroupMemberState): String = when (state) {
        GroupMemberState.INVITED -> t("در حال زنگ زدن", "Ringing")
        GroupMemberState.JOINED -> t("متصل", "Joined")
        GroupMemberState.DECLINED -> t("رد کرد", "Declined")
        GroupMemberState.LEFT -> t("خارج شد", "Left")
        GroupMemberState.MISSED -> t("بی‌پاسخ", "No answer")
        GroupMemberState.BUSY -> t("مشغول", "Busy")
    }

    // ---------------------------------------------------------- cloud account
    val cloudAccount = t("حساب ابری", "Cloud account")
    val cloudTitle = t("حساب کاربری ابری", "Cloud account")
    val cloudSubtitle = t(
        "ثبت‌نام امن، مدیریت دستگاه‌ها، جست‌وجوی کاربران با نام کاربری یا UUID، مخاطبین و مسدودسازی",
        "Secure registration, device management, user search by username or UUID, contacts and blocking"
    )
    val cloudLoginTab = t("ورود", "Sign in")
    val cloudRegisterTab = t("ثبت‌نام", "Register")
    val cloudRecoverTab = t("بازیابی", "Recover")
    val cloudUsername = t("نام کاربری", "Username")
    val cloudDisplayName = t("نام نمایشی (اختیاری)", "Display name (optional)")
    val cloudPassword = t("رمز عبور (حداقل ۸ کاراکتر)", "Password (min 8 characters)")
    val cloudConfirmPassword = t("تکرار رمز عبور", "Confirm password")
    val cloudRecoveryCode = t("کد بازیابی", "Recovery code")
    val cloudNewPassword = t("رمز عبور جدید", "New password")
    val cloudLoginButton = t("ورود به حساب", "Sign in")
    val cloudRegisterButton = t("ساخت حساب کاربری", "Create account")
    val cloudRecoverButton = t("بازیابی حساب", "Recover account")
    val cloudLogout = t("خروج از حساب ابری", "Sign out of cloud account")
    val cloudRefresh = t("تازه‌سازی", "Refresh")
    val cloudUserId = t("شناسهٔ کاربر (UUID)", "User ID (UUID)")
    val cloudDeviceId = t("شناسهٔ این دستگاه (UUID)", "This device ID (UUID)")
    val cloudCopy = t("کپی شناسه", "Copy ID")
    val cloudCopied = t("کپی شد", "Copied")
    val cloudDevices = t("دستگاه‌های این حساب", "Account devices")
    val cloudThisDevice = t("این دستگاه", "This device")
    val cloudRevoke = t("حذف دستگاه", "Revoke device")
    val cloudSearchTitle = t("جست‌وجوی کاربران", "Find users")
    val cloudSearchHint = t("نام کاربری یا UUID کاربر", "Username or user UUID")
    val cloudSearchButton = t("جست‌وجو", "Search")
    val cloudContacts = t("مخاطبین", "Contacts")
    val cloudBlocked = t("مسدود شده‌ها", "Blocked users")
    val cloudAddContact = t("افزودن مخاطب", "Add contact")
    val cloudRemoveContact = t("حذف", "Remove")
    val cloudBlock = t("مسدود کردن", "Block")
    val cloudUnblock = t("رفع مسدودیت", "Unblock")
    val cloudOnline = t("آنلاین", "Online")
    val cloudOffline = t("آفلاین", "Offline")
    val cloudNoResults = t("کاربری پیدا نشد", "No users found")
    val cloudNoContacts = t("هنوز مخاطبی نداری", "No contacts yet")
    val cloudNoBlocked = t("کسی مسدود نشده است", "No blocked users")
    val cloudRecoveryTitle = t("کدهای بازیابی حساب", "Account recovery codes")
    val cloudRecoveryWarning = t(
        "این کدها فقط همین یک بار نمایش داده می‌شوند. هر کدام را در جای امن نگه دار؛ هر کد فقط یک بار برای بازیابی رمز قابل استفاده است.",
        "These codes are shown only once. Keep them somewhere safe; each code can be used once to reset your password."
    )
    val cloudRecoveryConfirm = t("ذخیره کردم", "I saved them")
    val cloudLoading = t("در حال ارتباط با سرور…", "Connecting to server…")
    val cloudNetworkError = t(
        "ارتباط با سرور برقرار نشد. اتصال اینترنت و آدرس سرور را بررسی کن.",
        "Could not reach the server. Check the connection and server address."
    )
    val cloudServerLabel = t("سرور", "Server")
    val cloudAuthHint = t(
        "ورود ابری جدا از تماس‌های فعلی است و قابلیت‌های موجود را تغییر نمی‌دهد.",
        "Cloud sign-in is separate from the existing MQTT calls and does not change them."
    )
    val cloudPasswordTooShort = t(
        "رمز عبور باید حداقل ۸ کاراکتر باشد.",
        "Password must be at least 8 characters."
    )
    val cloudPasswordMismatch = t(
        "تکرار رمز عبور یکسان نیست.",
        "Passwords do not match."
    )
    val cloudFillRequired = t(
        "نام کاربری و رمز عبور را وارد کن.",
        "Enter your username and password."
    )

    // --------------------------------------------------------------- errors
    fun loginError(error: LoginError?): String = when (error) {
        LoginError.INVALID_USERNAME -> t(
            "نام کاربری باید ۳ تا ۲۰ حرف انگلیسی کوچک، عدد یا _ باشد.",
            "Username must be 3–20 lowercase English letters, digits, or _."
        )
        LoginError.TAKEN -> t(
            "این نام کاربری قبلاً برای دستگاه دیگری ثبت شده است. نام دیگری انتخاب کن.",
            "This username is already registered on another device. Try another one."
        )
        LoginError.NETWORK -> t(
            "ارتباط با رلهٔ اینترنتی برقرار نشد. اتصال اینترنت را بررسی کن و دوباره تلاش کن.",
            "Could not reach the internet relay. Check your connection and try again."
        )
        LoginError.TIMEOUT -> t(
            "پاسخی از رله نرسید. دوباره تلاش کن.",
            "The relay did not respond. Please try again."
        )
        null -> ""
    }

    fun notice(notice: Notice?): String = when (notice) {
        Notice.USER_OFFLINE -> t(
            "این کاربر دیگر آنلاین نیست.",
            "This user is no longer online."
        )
        Notice.MIC_UNAVAILABLE -> t(
            "برای تماس صوتی، اجازهٔ میکروفون لازم است.",
            "Microphone permission is needed for voice calls."
        )
        Notice.ALREADY_IN_CALL -> t(
            "همین حالا در یک تماس هستی.",
            "You are already in a call."
        )
        Notice.RELAY_UNAVAILABLE -> t(
            "اتصال به رله برقرار نیست. کمی بعد دوباره تلاش کن.",
            "The relay is not connected. Try again in a moment."
        )
        Notice.GROUP_NEEDS_TWO -> groupNeedTwo
        null -> ""
    }

    fun endReason(reason: EndReason?): String = when (reason) {
        EndReason.DECLINED -> t("تماس رد شد", "Call declined")
        EndReason.BUSY -> t("کاربر در تماس دیگری است", "User is on another call")
        EndReason.NO_ANSWER -> t("پاسخی داده نشد", "No answer")
        EndReason.CANCELLED -> t("تماس لغو شد", "Call cancelled")
        EndReason.MISSED -> t("تماس از دست رفت", "Missed call")
        EndReason.CONNECTION_LOST -> t(
            "ارتباط قطع شد؛ تماس پایان یافت",
            "Connection lost; call ended"
        )
        EndReason.AUDIO_ERROR -> t(
            "خطا در راه‌اندازی میکروفون یا بلندگو",
            "Could not start microphone or speaker"
        )
        EndReason.PEER_OFFLINE -> t(
            "مخاطب آفلاین شد؛ تماس پایان یافت",
            "User went offline; call ended"
        )
        EndReason.DIRECT_CONNECTION_FAILED -> t(
            "اتصال مستقیم WebRTC برقرار نشد؛ تماس پایان یافت",
            "Direct WebRTC connection failed; call ended"
        )
        EndReason.ENDED, null -> t("تماس پایان یافت", "Call ended")
    }
}
