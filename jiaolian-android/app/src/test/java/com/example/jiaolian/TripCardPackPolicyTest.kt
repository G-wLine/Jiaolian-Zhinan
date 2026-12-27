package com.example.jiaolian

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class TripCardPackPolicyTest {
    private fun app(page:CardPage?, number:String, name:String, fields:List<TripCardPack.Field> = emptyList()) =
        TripCardPack.Snapshot(TripHistory(),number,"",name,name,fields,page=page)

    @Test fun switchingAndSavingRetainBothApplications() {
        val a=app(CardPage.TRANSIT,"310000001234","甲")
        val b=app(CardPage.CITY_UNION,"200000004321","乙")
        val all=TripCardPack.Group(listOf(a,b),CardPage.CITY_UNION.id)
        val g=Gson().fromJson(Gson().toJson(all),TripCardPack.Group::class.java)
        assertEquals(listOf(a,b),g.apps)
        assertEquals(b,g.active())
        val changed=a.copy(name="甲更新后")
        assertEquals(listOf(changed,b),TripCardPack.mergeApplications(listOf(changed),g.apps))
    }

    @Test fun matchesSharedApplicationButNotCoincidentalNumberAcrossStandards() {
        val a=app(CardPage.TRANSIT,"310000005111","甲")
        val b=app(CardPage.CITY_UNION,"310000005111","甲")
        val c=app(CardPage.LINGNAN,"12345678","乙")
        assertNotEquals(TripCardPack.scopedKey(a),TripCardPack.scopedKey(b))
        assertFalse(TripCardPack.matches(listOf(a),TripCardPack.Group(listOf(b))))
        assertTrue(TripCardPack.matches(listOf(c,b),TripCardPack.Group(listOf(b))))
        assertNull(TripCardPack.scopedKey(a.copy(serial="00000000")))
    }

    @Test fun legacySnapshotNeedsSerialAndNameAndUnambiguousRead() {
        val old=app(null,"310000005111","甲")
        val a=app(CardPage.TRANSIT,"310000005111","甲")
        val b=app(CardPage.CITY_UNION,"310000005111","乙")
        val g=TripCardPack.Group(listOf(old))
        assertTrue(TripCardPack.matches(listOf(a,b),g))
        assertFalse(TripCardPack.matches(listOf(b),g))
        assertFalse(TripCardPack.matches(listOf(a,b.copy(name="甲")),g))
    }

    @Test fun migrationKeepsCardOrderNicknamesAndApplicationSnapshotsVerbatim() {
        val cardA=app(CardPage.TRANSIT,"310000001234","甲")
        val cardB=app(CardPage.CITY_UNION,"200000004321","乙")
        val group=Gson().toJson(TripCardPack.Group(listOf(cardA,cardB),CardPage.CITY_UNION.id))
        val snapshot=Gson().toJson(cardA.copy(page=null))
        val source=mapOf(
            "cards" to """[{"id":"new","name":"甲","last4":"1234","issuer":"机构","area":"地区","validity":"长期"},{"id":"old","name":"乙","last4":"4321"}]""",
            "alias:new" to "常用", "group:new" to group, "snapshot:old" to snapshot)
        val plan=TripCardDatabase.planLegacy(source)
        assertTrue(plan.allRecognized)
        assertEquals(listOf("new","old"),plan.rows.map { it.saved.id })
        assertEquals("长期",plan.rows[0].saved.validity)
        assertEquals("常用",plan.rows[0].alias)
        assertEquals(group,plan.rows[0].group)
        assertEquals(snapshot,plan.rows[1].snapshot)
        assertFalse(TripCardDatabase.planLegacy(source+("alias:orphan" to "不得丢弃")).allRecognized)
        assertFalse(TripCardDatabase.planLegacy(mapOf("cards" to "无法解析")).allRecognized)
    }

    @Test fun standardsFollowRecognizedApplication() {
        assertEquals("交通联合",CardStandards.forPage(CardPage.TRANSIT).name)
        assertEquals("住建部",CardStandards.forPage(CardPage.CITY_UNION).name)
        assertEquals("岭南通",CardStandards.forPage(CardPage.LINGNAN).name)
        assertEquals("八达通",CardStandards.forPage(CardPage.OCTOPUS).name)
        assertEquals("自定义钱包",CardStandards.forPage(CardPage("custom","自定义钱包")).name)
    }
}
