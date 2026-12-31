// miptv (operator edition of YAiPlayer). Original code. See docs/MIP_PLAYER.md.
package tv.own.owntv.core.mip

/** Where the operator's panel (miptv) lives. Only the MIP edition talks to it. */
object MipConfig {
    /** Only a debug build made with -Powntv.mipPanel (the CI walk-through, tools/ci/mip_walk.py) points it elsewhere. */
    @Volatile var BASE: String = "https://panel.mlist.bid"
}
