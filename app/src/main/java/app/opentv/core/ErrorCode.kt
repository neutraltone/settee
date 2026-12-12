/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import androidx.annotation.AnyRes
import app.opentv.R

/**
 * A problem's stable code, drawn first in an error's detail line (#304). The name is the code, and the
 * anchor of its entry on the website's troubleshooting page, so one that's been released is never
 * renamed, reused or given a different problem: retire it and add the next number.
 *
 * One code per problem, not per message: [sentences] that need the same fix share one. docs/ERRORS.md
 * lists the code in each error's row, and ErrorCodesTest keeps the two the same.
 */
enum class ErrorCode(@AnyRes vararg val sentences: Int) {
    // Starting up.
    S1(
        R.string.error_database_checking_tv,
        R.string.error_database_checking_device,
        R.string.error_database_update_tv,
        R.string.error_database_update_device,
        R.string.error_database_no_update_tv,
        R.string.error_database_no_update_device,
        R.string.error_database_offline_tv,
        R.string.error_database_offline_device,
    ),

    // The connection to a provider, and what it sends.
    C1(R.string.error_http_401, R.string.error_login),
    C2(R.string.error_cant_reach_tv, R.string.error_cant_reach_device),
    C3(R.string.error_timed_out),
    C4(R.string.error_http_429),
    C5(R.string.error_http_5xx),
    C6(R.string.error_account_inactive),
    C7(R.string.error_bad_address),
    C8(R.string.error_not_a_panel),
    C9(R.string.error_device_refused),
    C10(R.string.error_no_channels),
    C11(R.string.error_playlist_empty),
    C12(R.string.error_channel_list_memory_tv, R.string.error_channel_list_memory_device),
    C13(R.string.error_catalogue, R.string.guide_load_failed_desc),
    C14(R.string.error_test_failed),
    C15(R.string.vod_episodes_failed),
    C16(
        R.string.error_movies_list,
        R.string.error_shows_list,
        R.string.setup_failed_movies,
        R.string.setup_failed_shows,
    ),
    C17(R.string.refresh_save_failed),

    // Playing something.
    P1(R.string.error_http_403),
    P2(R.string.error_http_404),
    P3(R.string.error_anything_else),
    P4(R.string.error_http_451),
    P5(R.string.error_web_page),
    P6(R.string.error_unplayable_file),
    P7(R.string.error_addon_web_page, R.string.error_addon_unplayable_file),
    P8(R.string.error_damaged),
    P9(R.string.error_behind_live),
    P10(
        R.string.error_video_format_tv,
        R.string.error_video_format_device,
        R.string.error_format_tv,
        R.string.error_format_device,
    ),
    P11(R.string.error_audio_format_tv, R.string.error_audio_format_device),
    P12(R.string.error_out_of_memory_tv, R.string.error_out_of_memory_device),
    P13(R.string.error_too_big_tv, R.string.error_too_big_device),
    P14(R.string.error_no_first_frame_tv, R.string.error_no_first_frame_device),
    P15(R.string.error_live_ended),
    P16(R.string.playback_link_refused),
    P17(R.string.playback_no_catchup),
    P18(R.string.error_gone),

    // Torrents.
    T1(R.string.error_torrent_nobody_sharing),
    T2(R.string.error_torrent_no_space_tv, R.string.error_torrent_no_space_device),
    T3(R.string.error_torrent_timed_out),
    T4(R.string.error_torrent_unsupported),
    T5(R.string.error_torrent_failed),
    T6(R.string.error_torrents_off),

    // Recordings.
    R1(R.string.error_recording_missing),
    R2(R.string.error_recording_usb_missing),
    R3(R.string.rec_error_usb_no_folder, R.string.rec_error_usb_unavailable),
    R4(R.string.rec_error_failed),
    R5(R.string.rec_error_missed),
    R6(R.string.rec_error_missed_late),
    R7(R.string.rec_error_interrupted),
    R8(
        R.string.rec_error_full_tv,
        R.string.rec_error_full_device,
        R.string.rec_error_full_usb,
        R.string.rec_error_full_nas,
    ),
    R9(R.string.rec_error_channel_stopped),
    R10(R.string.rec_error_stopped_early),
    R11(R.string.rec_delete_failed),
    R12(R.string.recset_usb_no_picker_tv, R.string.recset_usb_no_picker_device),
    R13(R.string.recset_usb_not_kept),

    // A NAS.
    N1(
        R.string.sync_nas_failed,
        R.string.recset_status_failed,
        R.string.rec_error_nas_unreachable,
        R.string.rec_delete_failed_nas,
    ),
    N2(R.string.sync_nas_needs_setup),
    N3(R.plurals.sync_nas_unreadable),

    // TV guides.
    G1(R.string.error_guide, R.string.setup_failed_guide),
    G2(R.string.error_not_a_guide),
    G3(R.string.error_guide_empty),
    G4(R.string.settings_guide_bad_address),

    // Other devices: sync, setting up from a phone, and the channel manager.
    D1(
        R.string.sync_wrong_code,
        R.plurals.pairing_phone_wrong_code,
        R.string.pairing_phone_address_wrong_title,
        R.string.pairing_phone_address_wrong_body,
    ),
    D2(R.string.sync_receive_failed),
    D3(
        R.string.sync_share_no_network_tv,
        R.string.sync_share_no_network_device,
        R.string.pairing_no_network_tv,
        R.string.pairing_no_network_device,
        R.string.manager_no_network_tv,
        R.string.manager_no_network_device,
    ),
    D4(
        R.string.sync_share_failed_tv,
        R.string.sync_share_failed_device,
        R.string.pairing_failed_tv,
        R.string.pairing_failed_device,
        R.string.manager_failed_tv,
        R.string.manager_failed_device,
    ),
    D5(R.string.sync_share_timed_out, R.string.pairing_timed_out, R.string.manager_timed_out),
    D6(
        R.string.sync_share_too_many_codes,
        R.string.pairing_too_many_codes,
        R.string.manager_too_many_codes,
        R.string.pairing_phone_too_many_title,
        R.string.pairing_phone_too_many_body,
        R.string.pairing_phone_address_off_title,
        R.string.pairing_phone_address_off_body,
    ),
    D7(R.string.pairing_phone_local_only),
    D8(
        R.string.pairing_phone_missing_address,
        R.string.manager_page_nas_required,
        R.string.manager_page_url_required,
        R.string.manager_page_login_required,
        R.string.manager_page_mac_required,
        R.string.manager_page_provider_required,
    ),
    D9(R.string.manager_page_unreachable, R.string.manager_page_closed),
    D10(R.string.manager_page_not_saved),
    D11(R.string.manager_page_not_tested),
    D12(R.string.manager_page_not_loaded),

    // Updates to Settee.
    U1(R.string.about_check_failed),
    U2(R.string.update_failed_tv, R.string.update_failed_device),

    // Diagnostics.
    X1(R.string.diagnostics_database_failed, R.string.diagnostics_table_failed),
    X2(R.string.diagnostics_storage_failed, R.string.diagnostics_memory_failed),
    X3(R.string.diagnostics_log_failed),

    // Add-ons.
    A1(R.string.error_addon_cant_reach_tv, R.string.error_addon_cant_reach_device),
    A2(R.string.error_addon_timed_out),
    A3(R.string.error_addon_trouble),
    A4(R.string.error_not_an_addon_tv, R.string.error_not_an_addon_device),
    A5(R.string.error_addon_bad_address),
    A6(R.string.error_addon_no_match, R.string.error_addon_no_match_show),
    A7(
        R.string.error_addon_lookup_tv,
        R.string.error_addon_lookup_device,
        R.string.error_addon_lookup_show_tv,
        R.string.error_addon_lookup_show_device,
    ),

    // OpenSubtitles. B rather than O, which reads as a nought.
    B1(R.string.error_opensubtitles_none),
    B2(R.string.error_opensubtitles_unreachable_tv, R.string.error_opensubtitles_unreachable_device),
    B3(R.string.error_opensubtitles_trouble),
    B4(R.string.error_opensubtitles_key_rejected),
    B5(R.string.error_opensubtitles_limit_anonymous),
    B6(R.string.error_opensubtitles_limit_account, R.string.error_opensubtitles_limit_account_unknown),
    B7(R.string.error_opensubtitles_sign_in),
    B8(R.string.error_opensubtitles_token_tv, R.string.error_opensubtitles_token_device),
    B9(R.string.error_opensubtitles_not_saved_tv, R.string.error_opensubtitles_not_saved_device),
    B10(R.string.error_opensubtitles_not_kept_tv, R.string.error_opensubtitles_not_kept_device),
    B11(R.string.error_opensubtitles_sign_in_not_saved_tv, R.string.error_opensubtitles_sign_in_not_saved_device),
    ;

    companion object {
        private val bySentence by lazy { entries.flatMap { code -> code.sentences.map { it to code } }.toMap() }

        /** The code of the problem [sentence] words, or null for a string that isn't an error's. */
        fun of(@AnyRes sentence: Int): ErrorCode? = bySentence[sentence]

        /** The code saved as [name], or null for one this version doesn't know, saved by a newer one. */
        fun named(name: String?): ErrorCode? = entries.firstOrNull { it.name == name }
    }
}
