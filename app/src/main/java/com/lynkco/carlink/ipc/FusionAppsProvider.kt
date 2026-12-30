package com.lynkco.carlink.ipc

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.lynkco.carlink.LynkcoCarLinkApp
import com.lynkco.carlink.carlink.LinkPhase
import com.lynkco.carlink.carlink.NaviSnapshot
import com.lynkco.carlink.protocol.IccoaProto
import java.io.File
import java.io.FileNotFoundException

/**
 * Cross-process bridge exposing live ICCOA 2.0/3.0 Fusion Desktop apps, PNG icons,
 * navigation TBT state, and connection state to the native Lynk&Co OEM enhanced launcher (`ecarx.launcher3`).
 */
class FusionAppsProvider : ContentProvider() {

    private val matcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(AUTHORITY, "state", CODE_STATE)
        addURI(AUTHORITY, "apps", CODE_APPS)
        addURI(AUTHORITY, "icon/#", CODE_ICON)
        addURI(AUTHORITY, "navi", CODE_NAVI)
        addURI(AUTHORITY, "navi_icon", CODE_NAVI_ICON)
        addURI(AUTHORITY, "notifications", CODE_NOTIFICATIONS)
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val mgr = runCatching { LynkcoCarLinkApp.app.carLinkManager }.getOrNull() ?: return null
        val prefs = runCatching { LynkcoCarLinkApp.app.prefs }.getOrNull()
        return when (matcher.match(uri)) {
            CODE_STATE -> {
                val st = mgr.state
                val connected = st.phase == LinkPhase.CONNECTED || st.phase == LinkPhase.CASTING
                val apps = mgr.fusionApps
                val callerPkg = callingPackage
                val allowPin = callerPkg == null ||
                    callerPkg == context?.packageName ||
                    callerPkg == "ecarx.launcher3"
                MatrixCursor(
                    arrayOf("connected", "device_name", "phase", "pin_code", "vivo_mode", "app_count", "navigating")
                ).apply {
                    addRow(
                        arrayOf(
                            if (connected) 1 else 0,
                            st.deviceName.ifBlank { prefs?.carName ?: "Lynk&Co 820A" },
                            st.phase.name,
                            if (allowPin) st.pinCode else "",
                            prefs?.vivoDesktopMode?.name ?: "CAR_LAUNCHER_NAVI_CARD",
                            apps.size,
                            if (st.navi.navigating) 1 else 0,
                        )
                    )
                }
            }
            CODE_APPS -> {
                val apps = mgr.fusionApps
                MatrixCursor(
                    arrayOf("app_id", "label", "package_name", "category", "has_icon")
                ).apply {
                    for (app in apps) {
                        val iconFile = iconFileFor(context, app.appId)
                        val hasIcon = (app.iconBytes != null && app.iconBytes.isNotEmpty()) ||
                            (iconFile != null && iconFile.isFile && iconFile.length() > 0)
                        addRow(
                            arrayOf(
                                app.appId,
                                app.label,
                                app.packageName,
                                app.category,
                                if (hasIcon) 1 else 0,
                            )
                        )
                    }
                }
            }
            CODE_NAVI -> {
                val navi = mgr.state.navi
                val iconFile = naviIconFile(context)
                val hasIcon = (navi.directionIcon != null && navi.directionIcon.isNotEmpty()) ||
                    (navi.navigating && iconFile != null && iconFile.isFile && iconFile.length() > 0L)
                MatrixCursor(
                    arrayOf(
                        "navigating",
                        "distance",
                        "distance_unit",
                        "operation",
                        "where",
                        "title1",
                        "title2",
                        "app_id",
                        "direction_icon_id",
                        "has_icon",
                        "updated_at_ms",
                    )
                ).apply {
                    addRow(
                        arrayOf(
                            if (navi.navigating) 1 else 0,
                            navi.distance,
                            navi.distanceUnit,
                            navi.operation,
                            navi.where,
                            navi.title1,
                            navi.title2,
                            navi.appId,
                            navi.directionIconId,
                            if (hasIcon) 1 else 0,
                            navi.updatedAtMs,
                        )
                    )
                }
            }
            CODE_NOTIFICATIONS -> {
                val items = mgr.getActivePhoneNotifications()
                MatrixCursor(
                    arrayOf("id", "is_ongoing", "title", "text", "content_intent_id", "package_name")
                ).apply {
                    for (n in items) {
                        addRow(
                            arrayOf(
                                n.id,
                                if (n.isOngoing) 1 else 0,
                                n.title,
                                n.text,
                                n.contentIntentId,
                                n.packageName,
                            )
                        )
                    }
                }
            }
            else -> null
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val ctx = context ?: throw FileNotFoundException("No context")
        return when (matcher.match(uri)) {
            CODE_ICON -> {
                val appId = uri.lastPathSegment?.toIntOrNull()
                    ?: throw FileNotFoundException("Invalid appId in URI: $uri")
                val file = iconFileFor(ctx, appId)
                    ?: throw FileNotFoundException("No cache dir")
                if (!file.isFile || file.length() == 0L) {
                    val mgr = runCatching { LynkcoCarLinkApp.app.carLinkManager }.getOrNull()
                    val bytes = mgr?.fusionApps?.firstOrNull { it.appId == appId }?.iconBytes
                    if (bytes != null && bytes.isNotEmpty()) {
                        file.parentFile?.mkdirs()
                        file.writeBytes(bytes)
                    } else {
                        throw FileNotFoundException("Icon not cached for appId=$appId")
                    }
                }
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            CODE_NAVI_ICON -> {
                val file = naviIconFile(ctx) ?: throw FileNotFoundException("No cache dir")
                if (!file.isFile || file.length() == 0L) {
                    val mgr = runCatching { LynkcoCarLinkApp.app.carLinkManager }.getOrNull()
                    val bytes = mgr?.state?.navi?.directionIcon
                    if (bytes != null && bytes.isNotEmpty()) {
                        file.parentFile?.mkdirs()
                        file.writeBytes(bytes)
                    } else {
                        throw FileNotFoundException("Navigation direction icon not cached")
                    }
                }
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("Unsupported URI: $uri")
        }
    }

    override fun getType(uri: Uri): String? = when (matcher.match(uri)) {
        CODE_STATE -> "vnd.android.cursor.item/vnd.lynkco.carlink.state"
        CODE_APPS -> "vnd.android.cursor.dir/vnd.lynkco.carlink.app"
        CODE_ICON -> "image/png"
        CODE_NAVI -> "vnd.android.cursor.item/vnd.lynkco.carlink.navi"
        CODE_NAVI_ICON -> "image/png"
        CODE_NOTIFICATIONS -> "vnd.android.cursor.dir/vnd.lynkco.carlink.notification"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.lynkco.carlink.fusion"
        val URI_STATE: Uri = Uri.parse("content://$AUTHORITY/state")
        val URI_APPS: Uri = Uri.parse("content://$AUTHORITY/apps")
        val URI_NAVI: Uri = Uri.parse("content://$AUTHORITY/navi")
        val URI_NAVI_ICON: Uri = Uri.parse("content://$AUTHORITY/navi_icon")
        val URI_NOTIFICATIONS: Uri = Uri.parse("content://$AUTHORITY/notifications")
        const val ACTION_FUSION_STATE_CHANGED = "com.lynkco.carlink.ACTION_FUSION_STATE_CHANGED"
        const val ACTION_NAVI_STATE_CHANGED = "com.lynkco.carlink.ACTION_NAVI_STATE_CHANGED"
        const val ACTION_NOTIFICATIONS_CHANGED = "com.lynkco.carlink.ACTION_NOTIFICATIONS_CHANGED"
        const val ACTION_LAUNCH_FUSION_APP = "com.lynkco.carlink.ACTION_LAUNCH_FUSION_APP"
        const val ACTION_SEND_POI = "com.lynkco.carlink.ACTION_SEND_POI"
        const val EXTRA_APP_ID = "extra_app_id"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_LABEL = "extra_label"
        const val EXTRA_POI_NAME = "extra_poi_name"
        const val EXTRA_POI_ADDRESS = "extra_poi_address"
        const val EXTRA_POI_LAT = "extra_poi_lat"
        const val EXTRA_POI_LNG = "extra_poi_lng"
        const val EXTRA_POI_QUERY = "extra_poi_query"

        private const val CODE_STATE = 1
        private const val CODE_APPS = 2
        private const val CODE_ICON = 3
        private const val CODE_NAVI = 4
        private const val CODE_NAVI_ICON = 5
        private const val CODE_NOTIFICATIONS = 6

        @Volatile
        private var lastNaviIconHash: Int = 0

        fun cacheIcons(context: Context, apps: List<IccoaProto.PhoneAppInfo>) {
            val dir = File(context.cacheDir, "fusion_icons").apply { mkdirs() }
            for (app in apps) {
                val bytes = app.iconBytes ?: continue
                if (bytes.isEmpty()) continue
                runCatching {
                    val f = File(dir, "${app.appId}.png")
                    if (!f.isFile || f.length() != bytes.size.toLong()) {
                        f.writeBytes(bytes)
                    }
                }
            }
        }

        fun notifyUpdated(context: Context, connected: Boolean, appCount: Int) {
            runCatching {
                context.contentResolver.notifyChange(URI_STATE, null)
                context.contentResolver.notifyChange(URI_APPS, null)
            }
            val intent = Intent(ACTION_FUSION_STATE_CHANGED).apply {
                putExtra("connected", connected)
                putExtra("app_count", appCount)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            runCatching { context.sendBroadcast(intent) }
            // Also target OEM enhanced launcher directly for Android 8+ implicit broadcast rules
            runCatching {
                context.sendBroadcast(Intent(intent).setPackage("ecarx.launcher3"))
            }
        }

        fun notifyNavigationUpdated(context: Context, navi: NaviSnapshot) {
            val iconBytes = navi.directionIcon?.takeIf { it.isNotEmpty() }
            val hasIcon = navi.navigating && iconBytes != null
            runCatching {
                val file = naviIconFile(context)
                if (file != null) {
                    if (hasIcon && iconBytes != null) {
                        val hash = iconBytes.contentHashCode()
                        if (!file.isFile || file.length() != iconBytes.size.toLong() || hash != lastNaviIconHash) {
                            file.parentFile?.mkdirs()
                            file.writeBytes(iconBytes)
                            lastNaviIconHash = hash
                        }
                    } else if (!navi.navigating && file.exists()) {
                        file.delete()
                        lastNaviIconHash = 0
                    }
                }
            }
            runCatching {
                context.contentResolver.notifyChange(URI_NAVI, null)
                context.contentResolver.notifyChange(URI_STATE, null)
            }
            val intent = Intent(ACTION_NAVI_STATE_CHANGED).apply {
                putExtra("navigating", navi.navigating)
                putExtra("distance", navi.distance)
                putExtra("distance_unit", navi.distanceUnit)
                putExtra("operation", navi.operation)
                putExtra("where", navi.where)
                putExtra("title1", navi.title1)
                putExtra("title2", navi.title2)
                putExtra("app_id", navi.appId)
                putExtra("direction_icon_id", navi.directionIconId)
                putExtra("has_icon", hasIcon)
                putExtra("updated_at_ms", navi.updatedAtMs)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            runCatching { context.sendBroadcast(intent) }
            runCatching {
                context.sendBroadcast(Intent(intent).setPackage("ecarx.launcher3"))
            }
        }

        fun notifyNotificationsUpdated(context: Context, count: Int) {
            runCatching {
                context.contentResolver.notifyChange(URI_NOTIFICATIONS, null)
            }
            val intent = Intent(ACTION_NOTIFICATIONS_CHANGED).apply {
                putExtra("count", count)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            runCatching { context.sendBroadcast(intent) }
            runCatching {
                context.sendBroadcast(Intent(intent).setPackage("ecarx.launcher3"))
            }
        }

        private fun iconFileFor(context: Context?, appId: Int): File? {
            val ctx = context ?: return null
            return File(File(ctx.cacheDir, "fusion_icons"), "$appId.png")
        }

        private fun naviIconFile(context: Context?): File? {
            val ctx = context ?: return null
            return File(File(ctx.cacheDir, "fusion_icons"), "navi_direction.png")
        }
    }
}
