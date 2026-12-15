package io.github.sahilkoditkar.instadm

/**
 * What the phone's Back does, so it feels like an app rather than a website.
 *
 * 1. Something open on top of the page (a reel over a chat, a pop-up) is
 *    closed first. That happens before these rules (see MainActivity).
 * 2. The chat list (Messages) is home: Back there closes the app, however
 *    you got there and wherever you were before.
 * 3. Tabs don't pile up: a page you reached by tapping a tab (your profile)
 *    goes back to Messages, not to the tab you were on before it.
 * 4. Inside a tab, Back retraces the pages you opened from it, like a
 *    browser: profile → settings → a setting, then back, back, back.
 * 5. If there's nothing to retrace (e.g. after being sent back from a page
 *    that isn't allowed), Back goes to Messages.
 */
object BackRules {

    enum class Action { CLOSE_APP, TO_INBOX, GO_BACK }

    fun decide(onInbox: Boolean, onTabPage: Boolean, canGoBack: Boolean): Action = when {
        onInbox -> Action.CLOSE_APP
        onTabPage -> Action.TO_INBOX
        canGoBack -> Action.GO_BACK
        else -> Action.TO_INBOX
    }
}
