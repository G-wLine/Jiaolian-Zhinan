package com.example.jiaolian

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class TripRailUpdatesTest {
    @Before fun load() { DataStore.testAssets={java.io.File("src/main/assets",it).readText()} }
    @After fun clear() { DataStore.testAssets=null }

    private fun row(at:String,role:String,amount:String,station:String="测试站",city:String="2900",route:String="18号线"):Journey {
        val t=at.substring(0,2)+":"+at.substring(2,4)+":"+at.substring(4,6)
        return Journey("20261222"+at,1,"地铁",role,"电子钱包",amount,"",false,
            listOf(TripPoint(route=route,station=station,code=city,role=role,date="2026-12-22",time=t)))
    }
    private fun grouped(entry:Journey,adjust:Journey,exit:Journey):TripHistory=TripHistory(
        journeys=listOf(exit,adjust,entry),railJourneyLinks=listOf(RailJourneyLink(exit.stamp,adjust.stamp,entry.stamp)))
    private fun reason(history:TripHistory,adjust:Journey)=TripRailUpdates.reasons(history)[adjust]

    @Test fun followsEachSystemsFreeUpdateWindowWithoutChangingTheCharge() {
        val first=row("120000","进站","¥0.00")
        val free=row("121000","补票","¥0.00")
        assertEquals(TripRailUpdates.Reason.FREE_ENTRY,reason(TripHistory(journeys=listOf(first,free)),free))
        val late=row("121001","补票","¥0.00")
        assertEquals(null,reason(TripHistory(journeys=listOf(first,late)),late))
        val different=free.copy(points=free.points.map { it.copy(station="另一站") })
        assertEquals(null,reason(TripHistory(journeys=listOf(first,different)),different))
        val unknown=free.copy(amount="未核实")
        assertEquals(null,reason(TripHistory(journeys=listOf(first,unknown)),unknown))
        val szStart=row("120000","进站","¥0.00",city="5840")
        val szFree=row("122000","补票","¥0.00",city="5840")
        assertEquals(TripRailUpdates.Reason.FREE_ENTRY,reason(TripHistory(journeys=listOf(szStart,szFree)),szFree))
    }

    @Test fun distinguishesUnpaidExitPaidExitAndMissingEntry() {
        val first=row("120000","进站","¥0.00","起点")
        val adj=row("130000","补票","¥3.00")
        val exit=row("130020","出站","¥4.00")
        val zero=adj.copy(amount="¥0.00")
        assertEquals(TripRailUpdates.Reason.PAID_EXIT_UPDATE,reason(grouped(first,zero,exit),zero))
        assertEquals("出站付费更新 ¥0.00",TripRailUpdates.rowAmountLabel(TripRailUpdates.Reason.PAID_EXIT_UPDATE,zero.amount,true))
        assertEquals(null,reason(grouped(first,adj,exit),adj))
        assertEquals(null,reason(grouped(first,adj,exit.copy(amount="¥0.00")),adj))
        val unknown=adj.copy(amount="未核实")
        assertEquals(null,reason(grouped(first,unknown,exit),unknown))
        assertEquals(TripRailUpdates.Reason.ADD_ENTRY,reason(TripHistory(journeys=listOf(adj)),adj))
        assertEquals(null,reason(grouped(first,adj,exit.copy(amount="未核实")),adj))
        assertEquals("¥3.00",adj.amount)
        assertEquals("补票",adj.action)
    }

    @Test fun recognizesRealOverstayBySystemWithoutGlobalFallback() {
        val first=row("163947","进站","¥0.00","航头")
        val adj=row("214417","补票","¥3.00","沈梅路")
        val exit=row("214439","出站","¥4.00","沈梅路")
        assertEquals(TripRailUpdates.Reason.OVERSTAY,reason(grouped(first,adj,exit),adj))
        assertEquals("¥7.00",TripRecords.linkedDisplayTotal(listOf(exit,adj,first)))
        assertEquals("超时",TripRailUpdates.Reason.OVERSTAY.heading)
        assertEquals("补扣费 ¥3.00",TripRailUpdates.rowAmountLabel(TripRailUpdates.Reason.OVERSTAY,adj.amount,true))
        assertEquals("出站免费更新",TripRailUpdates.Reason.EXIT_UPDATE.label)
        assertEquals("出站免费更新",TripRailUpdates.withRemark("",TripRailUpdates.Reason.EXIT_UPDATE))
        val szFirst=row("120000","进站","¥0.00",city="5840")
        val szAdj=row("153010","补票","¥15.00",city="5840")
        val szExit=row("153030","出站","¥4.00",city="5840")
        assertEquals(TripRailUpdates.Reason.OVERSTAY,reason(grouped(szFirst,szAdj,szExit),szAdj))
        fun city(j:Journey,n:String)=j.copy(points=j.points.map { it.copy(code=n) })
        val unverified=city(szAdj,"3380")
        assertEquals(null,reason(grouped(city(szFirst,"3380"),unverified,city(szExit,"3380")),unverified))
    }
}
