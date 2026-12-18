/* This Source Code Form is subject to the Mozilla Public License, v. 2.0. */
package org.cyphra.browser;

/** Eligibility for the one pre-Gecko to ordinary blank Home transition. */
final class StartupHomePolicy {
    static boolean reuse(boolean initialSelection,boolean unowned,boolean ordinaryBlank,
                         boolean attached,boolean hasRemoteWidget) {
        return initialSelection&&unowned&&ordinaryBlank&&attached&&!hasRemoteWidget;
    }
    private StartupHomePolicy() {}
}
