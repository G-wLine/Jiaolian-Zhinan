package com.example.jiaolian
import java.io.File
import org.junit.Test
import org.junit.Before
import org.junit.After
import org.junit.Assert.assertEquals
class TripExportForeignUsageTest {
 @Before fun load() { DataStore.testAssets={ File("src/main/assets",it).readText() } }
 @After fun clear() { DataStore.testAssets=null }
 @Test fun scopesAndExplicitSiteNames() {
  fun check(expected:String,city:String,issuer:String,system:String,place:String="",fare:String="基准价") {
   assertEquals(expected,TripExportForeignUsage.suggest(city,issuer,system,place,fare))
  }
  check("优惠1","1100","2900","天津轨道交通")
  check("基准价","1100","1100","天津轨道交通")
  check("9.5折","1100","1000","天津公交")
  check("基准价","1100","2900","天津公交")
  check("9折","1240","2900","唐山公交","108路")
  check("基准价","1240","2900","唐山公交","1108路")
  check("有条件0元","1100","2900","天津轨道交通",fare="有条件0元")
 }

 @Test fun suXiChangGroupedFareAndAmount() {
  fun f(city:String,issuer:String,system:String,amount:String,place:String="",num:String="",fare:String="基准价") =
   TripExportForeignUsage.suggest(city,issuer,system,place,fare,amount,num)
  assertEquals("同本地优惠1",f("3050","3040","苏州公交","1.20","10路"))
  assertEquals("同本地优惠1",f("3050","3040","苏州公交","3.00","10路"))
  assertEquals("基准价",f("3050","3040","苏州公交","2.00","10路"))
  assertEquals("",f("3050","3040","苏州公交","1.33","10路"))
  assertEquals("同本地优惠3",f("3050","3050","苏州轨道交通","2.70","相门(1)","310483150123"))
  assertEquals("基准价",f("3050","3050","苏州轨道交通","3.00","相门(1)","310483030123"))
  assertEquals("同本地优惠1",f("3056","3050","昆山公交","1.20","昆山19路","310483030123"))
  assertEquals("9.5折",f("3050","3020","昆山公交","1.90","昆山4路"))
  assertEquals("",f("3020","3052","无锡地铁","2.00","三阳广场(1)"))
  assertEquals("同本地优惠1",f("3020","3040","江阴公路客运","1.90","江阴580路"))
  assertEquals("同本地优惠1",f("3020","3040","江阴公路客运","1.80","江阴580路"))
  assertEquals("同本地优惠1",f("3020","3040","宜兴公交","1.92","宜兴102路"))
  assertEquals("同本地优惠2",f("3040","3050","常州地铁","2.85","常州火车站(1)"))
  assertEquals("同本地优惠1",f("3040","3052","常州地铁","2.85","常州火车站(1)"))
  assertEquals("7折",f("3051","3040","太仓公交","1.40","太仓209路"))
  assertEquals("",f("3051","3040","太仓公交","1.40","1209路"))
  assertEquals("基准价",f("3051","3040","太仓公交","2.00","太仓201路"))
  assertEquals("可入闸",f("3050","3052","苏州轨道交通","0.00",fare="可入闸"))
  assertEquals("8折",f("3042","3050","金坛公交","1.60","236路"))
  assertEquals("金坛公交",TripExport.siteSystem("3042",2,false,"消费","常州公交","236路"))
  assertEquals("江阴公路客运",TripExport.siteSystem("3022",2,false,"消费","","江阴580路"))
  assertEquals("宜兴城乡公交",TripExport.siteSystem("3023",2,false,"消费","","宜兴243路"))
  assertEquals("",TripExport.siteSystem("3022",2,false,"消费","","999路"))
 }

 @Test fun approvedProvinceDefaultsAndSuzhouDedicatedService() {
  fun f(city:String,issuer:String,system:String,amount:String,place:String) =
   TripExportForeignUsage.suggest(city,issuer,system,place,"基准价",amount)
  assertEquals("优惠1",f("3050","1000","苏州公交","2.00","305路"))
  assertEquals("基准价",f("3050","1000","苏州公交","2.00","吴江临沪专线"))
  assertEquals("基准价",f("3050","3040","苏州公交","2.00","吴江盛泽专线"))
  assertEquals("基准价",f("3050","3020","苏州公交","2.00","示范区2路"))
  assertEquals("6折",f("3050","3050","苏州公交","1.20","106路"))
  assertEquals("优惠3",f("3050","3050","苏州公交","1.20","苏锡公交1号"))
  assertEquals("优惠2",f("3050","3052","苏州公交","2.00","718路"))
  assertEquals("同本地优惠1",f("3022","3010","江阴公路客运","1.90","江阴-常州"))
  assertEquals("基准价",f("3022","2900","江阴公路客运","2.00","江阴-常州"))
  assertEquals("优惠1",f("3020","3010","无锡地铁","2.00","江阴中医院(S1)"))
  assertEquals("基准价",f("3020","1000","无锡地铁","2.00","堰桥(1)"))
  assertEquals("同本地优惠2",f("3040","1000","常州地铁","2.85","清凉寺(1)"))
  assertEquals("同本地优惠1",f("3040","3052","常州地铁","2.85","常州北站(1)"))
 }
}
