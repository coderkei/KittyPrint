package com.kittyprint.app

import org.junit.Assert.*
import org.junit.Test

class PrinterProfileTest {
    @Test fun cyloRoundTripIsDeterministic() {
        val p=PrinterProfile.cylo
        val text=ProfileFile.encode(p)
        assertEquals(p,ProfileFile.decode(text))
        assertEquals(text,ProfileFile.encode(p))
        assertEquals(180,p.packetSize)
        assertEquals(10,p.packetDelay)
        assertTrue(p.response)
        assertEquals(16,p.rows)
    }

    @Test fun customProfileRoundTripPreservesAllPrinterSettings() {
        val settings=PrintSettings(PrinterProtocol.ESC_POS,56,30,false,4,8,256)
        val profile=PrinterProfile.fromSettings("プリンター / My printer = #2",settings)
        assertEquals(profile,ProfileFile.decode(ProfileFile.encode(profile)))
        assertEquals(settings,profile.applyTo(PrintSettings()))
    }

    @Test fun profileDoesNotChangePersonalPreferences() {
        val local=PrintSettings(reconnect=false,history=false,dynamic=true,theme="Dark")
        val text=ProfileFile.encode(PrinterProfile.fromSettings("Test",local))
        listOf("address","history","reconnect","theme","dynamic").forEach{assertFalse(text.contains(it))}
        val imported=ProfileFile.decode(text)
        val result=imported.applyTo(local)
        assertEquals(local,result)
        val different=PrintSettings()
        assertEquals(different,imported.applyTo(different))
    }

    @Test fun unsupportedVersionAndMalformedSettingsAreRejected() {
        val good=ProfileFile.encode(PrinterProfile.cylo)
        listOf(
            good.replace("version=1","version=9"),
            good.replace("packetDelay=10","packetDelay=0"),
            good.replace("packetSize=180","packetSize=9999"),
            good.replace("response=true","response=maybe"),
            good.replace("rows=16","rows=0"),
            good.replace("width=384","width=500"),
            good.replace("feed=4","feed=17"),
            good.replace("protocol=WALKPRINT","protocol=unknown"),
            good.replace("packetDelay=10\n",""),
            "arbitrary=not a profile",
            " ".repeat(ProfileFile.MAX_BYTES+1)
        ).forEach{bad->assertTrue("Accepted invalid profile",runCatching{ProfileFile.decode(bad)}.isFailure)}
    }

    @Test fun nameConflictsAreResolvedCaseInsensitively() {
        assertEquals("CYLO (3)",ProfileFile.availableName("CYLO",listOf("cylo","CYLO (2)")))
        val long="a".repeat(80)
        assertEquals(80,ProfileFile.availableName(long,listOf(long)).length)
    }
}
