// SPDX-License-Identifier: AGPL-3.0-only
package com.shilapi.xcertplay

import com.shilapi.xcertplay.host.R

/**
 * Single source of truth for the car-brand badge presets: the stored preference key, the localized
 * setting label and the packaged res/raw icon. The settings preview and the icon actually sent to
 * the iPhone both read this enum, so a badge can never be added to one side only.
 */
enum class CarBrandBadge(
    val key: String,
    val labelRes: Int,
    val iconRawRes: Int,
) {
    DEFAULT("default", R.string.settings_car_brand_default, R.raw.ic_car_home),
    WANGCHAO("wangchao", R.string.settings_car_brand_wangchao, R.raw.ic_car_wangchao),
    HAIYANG("haiyang", R.string.settings_car_brand_haiyang, R.raw.ic_car_haiyang),
    FANGCHENGBAO(
        "fangchengbao",
        R.string.settings_car_brand_fangchengbao,
        R.raw.ic_car_fangchengbao,
    ),
    DENZA("denza", R.string.settings_car_brand_denza, R.raw.ic_car_denza),
    YANGWANG("yangwang", R.string.settings_car_brand_yangwang, R.raw.ic_car_yangwang),
    LINGHUI("linghui", R.string.settings_car_brand_linghui, R.raw.ic_car_linghui),
    GEELY("geely", R.string.settings_car_brand_geely, R.raw.ic_car_geely),
    ;

    companion object {
        /** Branding only; do not broaden the existing vehicle-control hardware gates. */
        internal fun autoDefault(vararg identifiers: String): CarBrandBadge {
            val ids = identifiers.map { it.trim().lowercase(java.util.Locale.ROOT) }
            if (ids.any { it.contains("lynk") }) return DEFAULT
            return if (ids.any { it == "kx11" || it == "kx11_a2" || it == "geely_fx11" ||
                    it == "monjaro" || it == "xingyue l" || it == "geely" || it.startsWith("geely_") }) GEELY
                else DEFAULT
        }

        fun autoDefault(): CarBrandBadge = autoDefault(android.os.Build.PRODUCT, android.os.Build.DEVICE,
            android.os.Build.MODEL, android.os.Build.MANUFACTURER, android.os.Build.BRAND)

        /** Stored values from older builds or unknown keys fall back to the default BYD badge. */
        fun fromKey(key: String?): CarBrandBadge =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
