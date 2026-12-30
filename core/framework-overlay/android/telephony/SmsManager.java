// Overlay of core/framework/gen-src/android/telephony/SmsManager.java, the generated stub (tools/build-framework.sh).
// It differs in the app-specific SMS tokens, createAppSpecificSmsToken and createAppSpecificSmsTokenWithPackageInfo, which
// gave null: now a token of eleven characters that, in a text message that comes while the app runs, sends the given
// PendingIntent with the message (megler.Phone), as Android's telephony does -- once. Google Play services asks for one.
// And in dividing a text into the messages it takes (divideMessage gave none), and in what an app hears of a message it sends: Megler
// sends none by itself (an app that hands one to the phone's messages app, sms:, gets Windows' own with the text in it), and an app that
// waited for the word of it waited for ever. Now its PendingIntent says that the message was not sent, as Android's does where the phone
// cannot (RESULT_ERROR_GENERIC_FAILURE); a message without an address or a text is refused as Android refuses it.
// Everything else is the stub's, unchanged.
package android.telephony;

@SuppressWarnings({"unchecked", "rawtypes", "deprecation"})
public final class SmsManager {
    private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
    public static final int CDMA_SMS_RECORD_LENGTH = 255;
    public static final java.lang.String EXTRA_MMS_DATA = "android.telephony.extra.MMS_DATA";
    public static final java.lang.String EXTRA_MMS_HTTP_STATUS = "android.telephony.extra.MMS_HTTP_STATUS";
    public static final java.lang.String EXTRA_SIM_SUBSCRIPTION_ID = "android.telephony.extra.SIM_SUBSCRIPTION_ID";
    public static final java.lang.String EXTRA_SMS_MESSAGE = "android.telephony.extra.SMS_MESSAGE";
    public static final java.lang.String EXTRA_STATUS = "android.telephony.extra.STATUS";
    public static final java.lang.String MMS_CONFIG_ALIAS_ENABLED = "aliasEnabled";
    public static final java.lang.String MMS_CONFIG_ALIAS_MAX_CHARS = "aliasMaxChars";
    public static final java.lang.String MMS_CONFIG_ALIAS_MIN_CHARS = "aliasMinChars";
    public static final java.lang.String MMS_CONFIG_ALLOW_ATTACH_AUDIO = "allowAttachAudio";
    public static final java.lang.String MMS_CONFIG_APPEND_TRANSACTION_ID = "enabledTransID";
    public static final java.lang.String MMS_CONFIG_CLOSE_CONNECTION = "mmsCloseConnection";
    public static final java.lang.String MMS_CONFIG_EMAIL_GATEWAY_NUMBER = "emailGatewayNumber";
    public static final java.lang.String MMS_CONFIG_GROUP_MMS_ENABLED = "enableGroupMms";
    public static final java.lang.String MMS_CONFIG_HTTP_PARAMS = "httpParams";
    public static final java.lang.String MMS_CONFIG_HTTP_SOCKET_TIMEOUT = "httpSocketTimeout";
    public static final java.lang.String MMS_CONFIG_MAX_IMAGE_HEIGHT = "maxImageHeight";
    public static final java.lang.String MMS_CONFIG_MAX_IMAGE_WIDTH = "maxImageWidth";
    public static final java.lang.String MMS_CONFIG_MAX_MESSAGE_SIZE = "maxMessageSize";
    public static final java.lang.String MMS_CONFIG_MESSAGE_TEXT_MAX_SIZE = "maxMessageTextSize";
    public static final java.lang.String MMS_CONFIG_MMS_DELIVERY_REPORT_ENABLED = "enableMMSDeliveryReports";
    public static final java.lang.String MMS_CONFIG_MMS_ENABLED = "enabledMMS";
    public static final java.lang.String MMS_CONFIG_MMS_READ_REPORT_ENABLED = "enableMMSReadReports";
    public static final java.lang.String MMS_CONFIG_MULTIPART_SMS_ENABLED = "enableMultipartSMS";
    public static final java.lang.String MMS_CONFIG_NAI_SUFFIX = "naiSuffix";
    public static final java.lang.String MMS_CONFIG_NOTIFY_WAP_MMSC_ENABLED = "enabledNotifyWapMMSC";
    public static final java.lang.String MMS_CONFIG_RECIPIENT_LIMIT = "recipientLimit";
    public static final java.lang.String MMS_CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES = "sendMultipartSmsAsSeparateMessages";
    public static final java.lang.String MMS_CONFIG_SHOW_CELL_BROADCAST_APP_LINKS = "config_cellBroadcastAppLinks";
    public static final java.lang.String MMS_CONFIG_SMS_DELIVERY_REPORT_ENABLED = "enableSMSDeliveryReports";
    public static final java.lang.String MMS_CONFIG_SMS_TO_MMS_TEXT_LENGTH_THRESHOLD = "smsToMmsTextLengthThreshold";
    public static final java.lang.String MMS_CONFIG_SMS_TO_MMS_TEXT_THRESHOLD = "smsToMmsTextThreshold";
    public static final java.lang.String MMS_CONFIG_SUBJECT_MAX_LENGTH = "maxSubjectLength";
    public static final java.lang.String MMS_CONFIG_SUPPORT_HTTP_CHARSET_HEADER = "supportHttpCharsetHeader";
    public static final java.lang.String MMS_CONFIG_SUPPORT_MMS_CONTENT_DISPOSITION = "supportMmsContentDisposition";
    public static final java.lang.String MMS_CONFIG_UA_PROF_TAG_NAME = "uaProfTagName";
    public static final java.lang.String MMS_CONFIG_UA_PROF_URL = "uaProfUrl";
    public static final java.lang.String MMS_CONFIG_USER_AGENT = "userAgent";
    public static final int MMS_ERROR_CONFIGURATION_ERROR = 7;
    public static final int MMS_ERROR_DATA_DISABLED = 11;
    public static final int MMS_ERROR_HTTP_FAILURE = 4;
    public static final int MMS_ERROR_INACTIVE_SUBSCRIPTION = 10;
    public static final int MMS_ERROR_INVALID_APN = 2;
    public static final int MMS_ERROR_INVALID_SUBSCRIPTION_ID = 9;
    public static final int MMS_ERROR_IO_ERROR = 5;
    public static final int MMS_ERROR_MMS_DISABLED_BY_CARRIER = 12;
    public static final int MMS_ERROR_NO_DATA_NETWORK = 8;
    public static final int MMS_ERROR_RETRY = 6;
    public static final int MMS_ERROR_TOO_LARGE_FOR_TRANSPORT = 13;
    public static final int MMS_ERROR_UNABLE_CONNECT_MMS = 3;
    public static final int MMS_ERROR_UNSPECIFIED = 1;
    public static final int PREMIUM_SMS_CONSENT_ALWAYS_ALLOW = 3;
    public static final int PREMIUM_SMS_CONSENT_ASK_USER = 1;
    public static final int PREMIUM_SMS_CONSENT_NEVER_ALLOW = 2;
    public static final int PREMIUM_SMS_CONSENT_UNKNOWN = 0;
    public static final java.lang.String REGEX_PREFIX_DELIMITER = ",";
    public static final int RESULT_BLUETOOTH_DISCONNECTED = 27;
    public static final int RESULT_CANCELLED = 23;
    public static final int RESULT_ENCODING_ERROR = 18;
    public static final int RESULT_ERROR_FDN_CHECK_FAILURE = 6;
    public static final int RESULT_ERROR_GENERIC_FAILURE = 1;
    public static final int RESULT_ERROR_LIMIT_EXCEEDED = 5;
    public static final int RESULT_ERROR_NONE = 0;
    public static final int RESULT_ERROR_NO_SERVICE = 4;
    public static final int RESULT_ERROR_NULL_PDU = 3;
    public static final int RESULT_ERROR_RADIO_OFF = 2;
    public static final int RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED = 8;
    public static final int RESULT_ERROR_SHORT_CODE_NOT_ALLOWED = 7;
    public static final int RESULT_INTERNAL_ERROR = 21;
    public static final int RESULT_INVALID_ARGUMENTS = 11;
    public static final int RESULT_INVALID_BLUETOOTH_ADDRESS = 26;
    public static final int RESULT_INVALID_SMSC_ADDRESS = 19;
    public static final int RESULT_INVALID_SMS_FORMAT = 14;
    public static final int RESULT_INVALID_STATE = 12;
    public static final int RESULT_MODEM_ERROR = 16;
    public static final int RESULT_NETWORK_ERROR = 17;
    public static final int RESULT_NETWORK_REJECT = 10;
    public static final int RESULT_NO_BLUETOOTH_SERVICE = 25;
    public static final int RESULT_NO_DEFAULT_SMS_APP = 32;
    public static final int RESULT_NO_MEMORY = 13;
    public static final int RESULT_NO_RESOURCES = 22;
    public static final int RESULT_OPERATION_NOT_ALLOWED = 20;
    public static final int RESULT_RADIO_NOT_AVAILABLE = 9;
    public static final int RESULT_RECEIVE_DISPATCH_FAILURE = 500;
    public static final int RESULT_RECEIVE_INJECTED_NULL_PDU = 501;
    public static final int RESULT_RECEIVE_NULL_MESSAGE_FROM_RIL = 503;
    public static final int RESULT_RECEIVE_RUNTIME_EXCEPTION = 502;
    public static final int RESULT_RECEIVE_SQL_EXCEPTION = 505;
    public static final int RESULT_RECEIVE_URI_EXCEPTION = 506;
    public static final int RESULT_RECEIVE_WHILE_ENCRYPTED = 504;
    public static final int RESULT_REMOTE_EXCEPTION = 31;
    public static final int RESULT_REQUEST_NOT_SUPPORTED = 24;
    public static final int RESULT_RIL_ABORTED = 137;
    public static final int RESULT_RIL_ACCESS_BARRED = 122;
    public static final int RESULT_RIL_BLOCKED_DUE_TO_CALL = 123;
    public static final int RESULT_RIL_CANCELLED = 119;
    public static final int RESULT_RIL_DEVICE_IN_USE = 136;
    public static final int RESULT_RIL_ENCODING_ERR = 109;
    public static final int RESULT_RIL_GENERIC_ERROR = 124;
    public static final int RESULT_RIL_INTERNAL_ERR = 113;
    public static final int RESULT_RIL_INVALID_ARGUMENTS = 104;
    public static final int RESULT_RIL_INVALID_MODEM_STATE = 115;
    public static final int RESULT_RIL_INVALID_RESPONSE = 125;
    public static final int RESULT_RIL_INVALID_SIM_STATE = 130;
    public static final int RESULT_RIL_INVALID_SMSC_ADDRESS = 110;
    public static final int RESULT_RIL_INVALID_SMS_FORMAT = 107;
    public static final int RESULT_RIL_INVALID_STATE = 103;
    public static final int RESULT_RIL_MODEM_ERR = 111;
    public static final int RESULT_RIL_NETWORK_ERR = 112;
    public static final int RESULT_RIL_NETWORK_NOT_READY = 116;
    public static final int RESULT_RIL_NETWORK_REJECT = 102;
    public static final int RESULT_RIL_NO_MEMORY = 105;
    public static final int RESULT_RIL_NO_NETWORK_FOUND = 135;
    public static final int RESULT_RIL_NO_RESOURCES = 118;
    public static final int RESULT_RIL_NO_SMS_TO_ACK = 131;
    public static final int RESULT_RIL_NO_SUBSCRIPTION = 134;
    public static final int RESULT_RIL_OPERATION_NOT_ALLOWED = 117;
    public static final int RESULT_RIL_RADIO_NOT_AVAILABLE = 100;
    public static final int RESULT_RIL_REQUEST_NOT_SUPPORTED = 114;
    public static final int RESULT_RIL_REQUEST_RATE_LIMITED = 106;
    public static final int RESULT_RIL_SIMULTANEOUS_SMS_AND_CALL_NOT_ALLOWED = 121;
    public static final int RESULT_RIL_SIM_ABSENT = 120;
    public static final int RESULT_RIL_SIM_BUSY = 132;
    public static final int RESULT_RIL_SIM_ERROR = 129;
    public static final int RESULT_RIL_SIM_FULL = 133;
    public static final int RESULT_RIL_SIM_PIN2 = 126;
    public static final int RESULT_RIL_SIM_PUK2 = 127;
    public static final int RESULT_RIL_SMS_SEND_FAIL_RETRY = 101;
    public static final int RESULT_RIL_SUBSCRIPTION_NOT_AVAILABLE = 128;
    public static final int RESULT_RIL_SYSTEM_ERR = 108;
    public static final int RESULT_SMS_BLOCKED_DURING_EMERGENCY = 29;
    public static final int RESULT_SMS_SEND_FAILED_AFTER_MAX_RETRY = 138;
    public static final int RESULT_SMS_SEND_RETRY_FAILED = 30;
    public static final int RESULT_STATUS_SUCCESS = 0;
    public static final int RESULT_STATUS_TIMEOUT = 1;
    public static final int RESULT_SYSTEM_ERROR = 15;
    public static final int RESULT_UNEXPECTED_EVENT_STOP_SENDING = 28;
    public static final int RESULT_USER_NOT_ALLOWED = 33;
    public static final int SMS_CATEGORY_FREE_SHORT_CODE = 1;
    public static final int SMS_CATEGORY_NOT_SHORT_CODE = 0;
    public static final int SMS_CATEGORY_POSSIBLE_PREMIUM_SHORT_CODE = 3;
    public static final int SMS_CATEGORY_PREMIUM_SHORT_CODE = 4;
    public static final int SMS_CATEGORY_STANDARD_SHORT_CODE = 2;
    public static final int SMS_MESSAGE_PERIOD_NOT_SPECIFIED = -1;
    public static final int SMS_MESSAGE_PRIORITY_NOT_SPECIFIED = -1;
    public static final int SMS_RECORD_LENGTH = 176;
    public static final int SMS_RP_CAUSE_CALL_BARRING = 10;
    public static final int SMS_RP_CAUSE_CONGESTION = 42;
    public static final int SMS_RP_CAUSE_DESTINATION_OUT_OF_ORDER = 27;
    public static final int SMS_RP_CAUSE_FACILITY_NOT_IMPLEMENTED = 69;
    public static final int SMS_RP_CAUSE_FACILITY_NOT_SUBSCRIBED = 50;
    public static final int SMS_RP_CAUSE_FACILITY_REJECTED = 29;
    public static final int SMS_RP_CAUSE_INFORMATION_ELEMENT_NON_EXISTENT = 99;
    public static final int SMS_RP_CAUSE_INTERWORKING_UNSPECIFIED = 127;
    public static final int SMS_RP_CAUSE_INVALID_MANDATORY_INFORMATION = 96;
    public static final int SMS_RP_CAUSE_INVALID_MESSAGE_REFERENCE_VALUE = 81;
    public static final int SMS_RP_CAUSE_MESSAGE_INCOMPATIBLE_WITH_PROTOCOL_STATE = 98;
    public static final int SMS_RP_CAUSE_MESSAGE_TYPE_NON_EXISTENT = 97;
    public static final int SMS_RP_CAUSE_NETWORK_OUT_OF_ORDER = 38;
    public static final int SMS_RP_CAUSE_OPERATOR_DETERMINED_BARRING = 8;
    public static final int SMS_RP_CAUSE_PROTOCOL_ERROR = 111;
    public static final int SMS_RP_CAUSE_RESERVED = 11;
    public static final int SMS_RP_CAUSE_RESOURCES_UNAVAILABLE = 47;
    public static final int SMS_RP_CAUSE_SEMANTICALLY_INCORRECT_MESSAGE = 95;
    public static final int SMS_RP_CAUSE_SHORT_MESSAGE_TRANSFER_REJECTED = 21;
    public static final int SMS_RP_CAUSE_TEMPORARY_FAILURE = 41;
    public static final int SMS_RP_CAUSE_UNALLOCATED_NUMBER = 1;
    public static final int SMS_RP_CAUSE_UNIDENTIFIED_SUBSCRIBER = 28;
    public static final int SMS_RP_CAUSE_UNKNOWN_SUBSCRIBER = 30;
    public static final int STATUS_ON_ICC_FREE = 0;
    public static final int STATUS_ON_ICC_READ = 1;
    public static final int STATUS_ON_ICC_SENT = 5;
    public static final int STATUS_ON_ICC_UNREAD = 3;
    public static final int STATUS_ON_ICC_UNSENT = 7;
    public static android.telephony.SmsManager getDefault() { return new SmsManager(); }
    public static int getDefaultSmsSubscriptionId() { return 0; }
    public static android.telephony.SmsManager getSmsManagerForContextAndSubscriptionId(android.content.Context p0, int p1) { return new SmsManager(); }
    public static android.telephony.SmsManager getSmsManagerForSubscriptionId(int p0) { return new SmsManager(); }
    public static java.util.Set getSmsOtpTrustedPackages(android.content.Context p0, android.os.UserHandle p1) { return new java.util.HashSet(); }
    public static boolean isAppTrustedForSmsOtp(android.content.Context p0, java.lang.String p1, int p2) { return false; }
    public int checkSmsShortCodeDestination(java.lang.String p0, java.lang.String p1) { return 0; }
    public void clearStorageMonitorMemoryStatusOverride() {}
    public boolean copyMessageToIcc(byte[] p0, byte[] p1, int p2) { return false; }
    public java.lang.String createAppSpecificSmsToken(android.app.PendingIntent intent) { return megler.Phone.token(intent, null); }
    public java.lang.String createAppSpecificSmsTokenWithPackageInfo(java.lang.String prefixes, android.app.PendingIntent intent) { return megler.Phone.token(intent, prefixes); }
    public android.telephony.SmsManager createForSubscriptionId(int p0) { return this; }
    public boolean deleteMessageFromIcc(int p0) { return false; }
    public boolean disableCellBroadcastRange(int p0, int p1, int p2) { return false; }
    public java.util.ArrayList<String> divideMessage(java.lang.String text) {
        if (text == null) throw new IllegalArgumentException("text is null");
        return SmsMessage.fragmentText(text);
    }
    private static void addressed(java.lang.String to) { if (android.text.TextUtils.isEmpty(to)) throw new IllegalArgumentException("Invalid destinationAddress"); }
    private static void notSent(java.lang.String to, java.lang.String text, android.app.PendingIntent sent) {
        addressed(to);
        if (android.text.TextUtils.isEmpty(text)) throw new IllegalArgumentException("Invalid message body");
        notSent(sent);
    }
    private static void notSent(java.lang.String to, java.util.List<String> parts, java.util.List<android.app.PendingIntent> sent) {
        addressed(to);
        if (parts == null || parts.size() < 1) throw new IllegalArgumentException("Invalid message body");
        for (int i = 0; i < parts.size(); i++) notSent(sent != null && i < sent.size() ? sent.get(i) : null);
    }
    private static void notSent(android.app.PendingIntent sent) {
        android.util.Log.i("Megler", "phone: a text message of the app's is not sent: Megler sends none by itself" + (sent != null ? "; its PendingIntent is told" : ""));
        if (sent == null) return;
        try { sent.send(RESULT_ERROR_GENERIC_FAILURE); } catch (android.app.PendingIntent.CanceledException e) { android.util.Log.i("Megler", "phone: that PendingIntent was cancelled"); }
    }
    public void downloadMultimediaMessage(android.content.Context p0, java.lang.String p1, android.net.Uri p2, android.os.Bundle p3, android.app.PendingIntent p4) {}
    public void downloadMultimediaMessage(android.content.Context p0, java.lang.String p1, android.net.Uri p2, android.os.Bundle p3, android.app.PendingIntent p4, long p5) {}
    public boolean enableCellBroadcastRange(int p0, int p1, int p2) { return false; }
    public java.util.ArrayList getAllMessagesFromIcc() { return (meglerProps.get("AllMessagesFromIcc") != null ? (java.util.ArrayList) meglerProps.get("AllMessagesFromIcc") : new java.util.ArrayList()); }
    public android.os.Bundle getCarrierConfigValues() { return (android.os.Bundle) meglerProps.get("CarrierConfigValues"); }
    public java.lang.String getImsSmsFormat() { return (java.lang.String) meglerProps.get("ImsSmsFormat"); }
    public java.util.List getMessagesFromIcc() { return (meglerProps.get("MessagesFromIcc") != null ? (java.util.List) meglerProps.get("MessagesFromIcc") : new java.util.ArrayList()); }
    public int getPremiumSmsConsent(java.lang.String p0) { return 0; }
    public int getSmsCapacityOnIcc() { return (meglerProps.get("SmsCapacityOnIcc") instanceof Integer ? (Integer) meglerProps.get("SmsCapacityOnIcc") : 0); }
    public void getSmsMessagesForFinancialApp(android.os.Bundle p0, java.util.concurrent.Executor p1, android.telephony.SmsManager.FinancialSmsCallback p2) {}
    public java.lang.String getSmscAddress() { return (java.lang.String) meglerProps.get("SmscAddress"); }
    public android.net.Uri getSmscIdentity() { return (android.net.Uri) meglerProps.get("SmscIdentity"); }
    public int getSubscriptionId() { return (meglerProps.get("SubscriptionId") instanceof Integer ? (Integer) meglerProps.get("SubscriptionId") : 0); }
    public long getWapMessageSize(java.lang.String p0) { return 0L; }
    public void injectSmsPdu(byte[] p0, java.lang.String p1, android.app.PendingIntent p2) {}
    public boolean isImsSmsSupported() { return (meglerProps.get("ImsSmsSupported") instanceof Boolean ? (Boolean) meglerProps.get("ImsSmsSupported") : false); }
    public boolean isSMSPromptEnabled() { return (meglerProps.get("SMSPromptEnabled") instanceof Boolean ? (Boolean) meglerProps.get("SMSPromptEnabled") : false); }
    public void resetAllCellBroadcastRanges() {}
    public void sendDataMessage(java.lang.String to, java.lang.String center, short port, byte[] data, android.app.PendingIntent sent, android.app.PendingIntent delivered) {
        addressed(to);
        if (data == null || data.length == 0) throw new IllegalArgumentException("Invalid message data");
        notSent(sent);
    }
    public void sendMultimediaMessage(android.content.Context c, android.net.Uri content, java.lang.String place, android.os.Bundle config, android.app.PendingIntent sent) {
        if (content == null) throw new IllegalArgumentException("Uri contentUri null");
        notSent(sent);
    }
    public void sendMultimediaMessage(android.content.Context c, android.net.Uri content, java.lang.String place, android.os.Bundle config, android.app.PendingIntent sent, long id) { sendMultimediaMessage(c, content, place, config, sent); }
    public void sendMultipartTextMessage(java.lang.String to, java.lang.String center, java.util.ArrayList<String> parts, java.util.ArrayList<android.app.PendingIntent> sent, java.util.ArrayList<android.app.PendingIntent> delivered) { notSent(to, parts, sent); }
    public void sendMultipartTextMessage(java.lang.String to, java.lang.String center, java.util.ArrayList<String> parts, java.util.ArrayList<android.app.PendingIntent> sent, java.util.ArrayList<android.app.PendingIntent> delivered, int priority, boolean more, int period) { notSent(to, parts, sent); }
    public void sendMultipartTextMessage(java.lang.String to, java.lang.String center, java.util.List<String> parts, java.util.List<android.app.PendingIntent> sent, java.util.List<android.app.PendingIntent> delivered, long id) { notSent(to, parts, sent); }
    public void sendMultipartTextMessage(java.lang.String to, java.lang.String center, java.util.List<String> parts, java.util.List<android.app.PendingIntent> sent, java.util.List<android.app.PendingIntent> delivered, java.lang.String pkg, java.lang.String tag) { notSent(to, parts, sent); }
    public void sendMultipartTextMessageWithoutPersisting(java.lang.String to, java.lang.String center, java.util.List<String> parts, java.util.List<android.app.PendingIntent> sent, java.util.List<android.app.PendingIntent> delivered) { notSent(to, parts, sent); }
    public void sendTextMessage(java.lang.String to, java.lang.String center, java.lang.String text, android.app.PendingIntent sent, android.app.PendingIntent delivered) { notSent(to, text, sent); }
    public void sendTextMessage(java.lang.String to, java.lang.String center, java.lang.String text, android.app.PendingIntent sent, android.app.PendingIntent delivered, int priority, boolean more, int period) { notSent(to, text, sent); }
    public void sendTextMessage(java.lang.String to, java.lang.String center, java.lang.String text, android.app.PendingIntent sent, android.app.PendingIntent delivered, long id) { notSent(to, text, sent); }
    public void sendTextMessageWithoutPersisting(java.lang.String to, java.lang.String center, java.lang.String text, android.app.PendingIntent sent, android.app.PendingIntent delivered) { notSent(to, text, sent); }
    public void setPremiumSmsConsent(java.lang.String p0, int p1) {}
    public boolean setSmscAddress(java.lang.String p0) { return false; }
    public void setStorageMonitorMemoryStatusOverride(boolean p0) { meglerProps.put("StorageMonitorMemoryStatusOverride", Boolean.valueOf(p0)); }
    public boolean updateMessageOnIcc(int p0, int p1, byte[] p2) { return false; }
    protected SmsManager() {}
    public static abstract class FinancialSmsCallback {
        private final java.util.HashMap<String, Object> meglerProps = new java.util.HashMap<>();
        public FinancialSmsCallback() {}
        public abstract void onFinancialSmsMessages(android.database.CursorWindow p0);
    }
}
