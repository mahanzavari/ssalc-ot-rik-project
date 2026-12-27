package com.example.myapplication.update

import org.json.JSONObject

internal data class UpdateRelease(
    val versionCode: Long,
    val versionName: String,
    val minimumSupportedVersionCode: Long,
    val apkFileName: String,
    val tag: String,
    val notes: String
) {
    init {
        require(versionCode in 1..2_100_000_000L)
        require(minimumSupportedVersionCode in 1..versionCode)
        require(versionName.isNotBlank() && versionName.length <= 80)
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,149}\\.apk").matches(apkFileName))
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}").matches(tag))
    }

    val apkUrl: String get() = assetUrl(tag, apkFileName)

    fun requirement(installed: Long): UpdateRequirement = when {
        installed < minimumSupportedVersionCode -> UpdateRequirement.REQUIRED
        installed < versionCode -> UpdateRequirement.OPTIONAL
        else -> UpdateRequirement.CURRENT
    }

    fun toCache(): String = JSONObject()
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("minimumSupportedVersionCode", minimumSupportedVersionCode)
        .put("apkFileName", apkFileName)
        .put("tag", tag)
        .put("notes", notes)
        .toString()

    companion object {
        const val REPOSITORY = "mahanzavari/ssalc-ot-rik-project"

        fun assetUrl(tag: String, name: String) =
            "https://github.com/$REPOSITORY/releases/download/$tag/$name"

        fun parse(json: JSONObject, tag: String, notes: String) = UpdateRelease(
            versionCode = json.integer("versionCode"),
            versionName = json.get("versionName") as String,
            minimumSupportedVersionCode = json.integer("minimumSupportedVersionCode"),
            apkFileName = json.get("apkFileName") as String,
            tag = tag,
            notes = notes
        )

        private fun JSONObject.integer(key: String): Long = when (val value = get(key)) {
            is Int -> value.toLong()
            is Long -> value
            else -> throw IllegalArgumentException(key)
        }
    }
}

internal enum class UpdateRequirement { CURRENT, OPTIONAL, REQUIRED }
