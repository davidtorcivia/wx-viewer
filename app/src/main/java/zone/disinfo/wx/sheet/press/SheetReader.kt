package zone.disinfo.wx.sheet.press

import zone.disinfo.wx.city.PackRefused
import zone.disinfo.wx.city.Refusal
import zone.disinfo.wx.sheet.SheetPack

/** The bytes of `<land>.sheets`, lands/gallery/sheet/FORMAT.md. The only file that knows them: what else a pack holds, it hands to the press in types of its own. */
internal object SheetReader {
    /** Throws [PackRefused] if anything in it is not as it should be; [Refusal.Newer] for a pack that this app is too old for. NOT BUILT YET. */
    fun open(file: ByteArray, sha256: String): SheetPack = throw PackRefused(Refusal.Newer, "no sheets can be read yet")
}
