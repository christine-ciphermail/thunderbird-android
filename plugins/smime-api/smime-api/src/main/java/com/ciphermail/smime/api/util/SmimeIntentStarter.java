/*
 * Copyright (c) Ciphermail B.V.
 *
 * Based on OpenPgpIntentStarter of Thunderbird for Android (Apache License 2.0).
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.ciphermail.smime.api.util;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityOptions;
import android.content.IntentSender;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.Nullable;

/**
 * Opens the screen a provider hands over with {@link SmimeApi#RESULT_CODE_USER_INTERACTION_REQUIRED} (consent,
 * the passphrase of the key store, looking up a certificate).
 *
 * <p>Use this instead of calling {@code startIntentSenderForResult} directly. From Android 14 the system
 * blocks the screen ("background activity launch blocked") unless the app that opens it says that the
 * provider may use the app's place in the foreground; the screen then never shows and the result is
 * {@code RESULT_CANCELED}. Mirrors {@code OpenPgpIntentStarter} of the OpenPGP API.</p>
 */
public final class SmimeIntentStarter {

    private SmimeIntentStarter() {
    }

    /**
     * Open the provider's screen and get its result in {@code onActivityResult}. On {@code RESULT_OK} run the
     * same action again.
     *
     * @param activity     the activity that is on screen
     * @param intentSender {@code pendingIntent.getIntentSender()} of the {@link SmimeApi#RESULT_INTENT} extra
     * @param requestCode  the request code for {@code onActivityResult}
     */
    public static void startIntentSenderForResult(Activity activity, IntentSender intentSender, int requestCode)
            throws IntentSender.SendIntentException {
        activity.startIntentSenderForResult(intentSender, requestCode, null, 0, 0, 0, buildOptionsBundle());
    }

    /**
     * The options to pass when the screen is opened in another way than through
     * {@link #startIntentSenderForResult} (a fragment, an Activity Result launcher).
     *
     * @return the options, or {@code null} on Android versions that need none
     */
    @Nullable
    @SuppressWarnings("deprecation")
    @SuppressLint("ObsoleteSdkInt") // this source is also compiled into apps that support older versions
    public static Bundle buildOptionsBundle() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions options = ActivityOptions.makeBasic();

            options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS);
            // Lets the provider see which app opened the screen.
            options.setShareIdentityEnabled(true);

            return options.toBundle();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions options = ActivityOptions.makeBasic();

            options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            options.setShareIdentityEnabled(true);

            return options.toBundle();
        }

        return null;
    }
}
