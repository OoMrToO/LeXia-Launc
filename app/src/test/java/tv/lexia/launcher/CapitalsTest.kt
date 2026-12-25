package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** 25 Aralık: a platform's name in capitals as it writes itself, the words around it as Turkish does ("NETFLİX · DÜN GELDİ" before). */
class CapitalsTest {
    @Test fun aPlatformKeepsItsOwnLetters() {
        assertEquals("NETFLIX  ·  DÜN GELDİ", capitals("Netflix  ·  dün geldi"))
        assertEquals("NETFLIX'TE YENİ", capitals("Netflix'te yeni"))
        assertEquals("DISNEY+, PRIME VIDEO, MUBI", capitals("Disney+, Prime Video, MUBI"))
        assertEquals("TABİİ'DE YENİ BİR DİZİ", capitals("tabii'de yeni bir dizi"))
        assertEquals("YENİ BÖLÜM  ·  IŞIK", capitals("Yeni bölüm  ·  ışık"))
    }
}
