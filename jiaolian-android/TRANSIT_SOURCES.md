# 交易识别数据来源

- 地区、站点与卡产品优先使用项目原表。补漏依据 [读卡识途反馈平台](https://support.domosekai.com/bugs/) 工单 1289、1234、1262、1282、1279、1299 和 1300。公交解析和终端数据来自用户提供的两份 1.7.17 字典。
- 线路识别色取自 [Rail Map Generator Palette](https://github.com/railmapgen/rmg-palette)，按城市及线路名称匹配。
- [北京票制说明](https://english.beijing.gov.cn/latest/news/202607/t20260704_4747013.html) 和 [南京票制说明](https://fgw.nanjing.gov.cn/njsfzhggwyh/202601/P020260107586054627681.pdf#page=5)。
- [上海市政府票制说明](https://english.shanghai.gov.cn/en-Latest-WhatsNew/20261124/4aca2228b08a463c8dd110794cb5fb0d.html)。
- 标志仅用于区分交通系统，商标归原权利方。以下为图形来源。

- [1000](https://upload.wikimedia.org/wikipedia/commons/3/36/Beijing_Subway_simplified_logo.svg)
- [2210](https://upload.wikimedia.org/wikipedia/zh/2/21/Shenyang_Metro_Logo.png)
- [2220](https://upload.wikimedia.org/wikipedia/zh/c/ca/Logo_of_Dalian_Metro.jpg)
- [2610](https://upload.wikimedia.org/wikipedia/zh/4/42/Harbin_Metro_logo_with_text.png)
- [2900](https://upload.wikimedia.org/wikipedia/zh/8/82/Shanghai_Metro_Logo.svg)
- [3010](https://upload.wikimedia.org/wikipedia/commons/0/01/Nanjing_Metro_Logo.svg)
- [3040](https://upload.wikimedia.org/wikipedia/zh/5/53/Changzhou_Metro_Logo.png)
- [3050](https://upload.wikimedia.org/wikipedia/zh/2/2f/Suzhou_Metro_logo.svg)
- [3060](https://upload.wikimedia.org/wikipedia/zh/8/81/南通轨道交通标志.jpeg)
- [3330](https://upload.wikimedia.org/wikipedia/zh/2/2c/Wenzhou_Rail_Transit_Logo.svg)
- [3610](https://upload.wikimedia.org/wikipedia/zh/8/88/Hefei_Metro_Logo.png)
- [3620](https://upload.wikimedia.org/wikipedia/zh/4/48/Wuhu_RT_Logo.png)
- [3910](https://upload.wikimedia.org/wikipedia/zh/6/60/Fuzhou_Metro_logo.png)
- [3930](https://upload.wikimedia.org/wikipedia/commons/6/6b/AMTR_LOGO_(Blue).png)
- [4210](https://upload.wikimedia.org/wikipedia/zh/6/6b/Nanchang_Metro_logo.jpg)
- [4510](https://upload.wikimedia.org/wikipedia/commons/1/19/JinanMetro_Logo.svg)
- [5510](https://upload.wikimedia.org/wikipedia/zh/e/eb/Changsha_Metro_logo.svg)
- [5810](https://upload.wikimedia.org/wikipedia/commons/f/f2/Guangzhou_Metro_logo.svg)
- [5840](https://upload.wikimedia.org/wikipedia/zh/7/70/Shenzhen_Metro_logo.svg)
- [6900](https://upload.wikimedia.org/wikipedia/zh/c/c7/Chongqing_Rail_Transit_logo.svg)
- [7910](https://upload.wikimedia.org/wikipedia/zh/2/20/Xi'an_Metro_Logo.png)
- [8210](https://upload.wikimedia.org/wikipedia/zh/4/40/Lanzhou_Rail_Transit_Logo.png)
- [8810](https://upload.wikimedia.org/wikipedia/zh/0/0d/URUMQI_METRO_LOGO.png)
- [0344](https://upload.wikimedia.org/wikipedia/zh/8/8f/MTR_Logo_with_text.png)
- [B3010](https://upload.wikimedia.org/wikipedia/commons/5/50/Nanjing_Bus_Logo.svg)
- [B5840](https://upload.wikimedia.org/wikipedia/zh/8/88/Shenzhen_Bus_Group_Logo.png)

## 读卡识途 1.7.17 公交线路规则

对照中国版 1.7.17 的 161 个地区码入口，`trip-named-bus.json` 收录两轮新增的 61 个地区码、643 条可用交易地区及原始线路字段独立核实的命名条件。键是字段起点开始的匹配模式，`?` 只表示该位不参与判断；保留原有设备、精确覆盖和站点相关规则。小程序用等值数据。项目自有的上海 3681 → 南南线不属于这份规则。

金华 081–085 → B1路–B5路、601–609 → Y1路–Y9路，按原始字段第 2–4 位判断，不为 1081 单列。另按原规则接入银川游字头、西宁标记，以及上海 0835、3719 的历史时间分支；英文编号样式按界面惯例加「路」，专名保持原样。仍依赖额外输入（例如未经确认的运营侧字段）或无法由现有记录安全还原的分支不替换当前规则。本表不是全国实时线路清单，也不代表与读卡识途所有交易入口完全一致。

第二轮回查实际读卡入口：读卡识途的 0x1E 路线输入取记录字节 10–15（从 0 起算），交易地区取 32–33，额外参与判定的地区字段取 36–37。派发用的地区可能在调用线路解析前被重新归类，不能把它一律等同于记录原交易地区。北京的线路前缀标记取原线路字段第 9–12 字符（记录字节 14–15）；苏州 3050 的吴江分支按前置标记分别读第 5–8 字符或第 3–6 字符。已核实并追加 273 条命名条件，未把 3050 的吴江规则套到 3052 的昆山记录。部分跨区重归类、按发卡地或设备上下文选择的入口仍需独立验证，不以单独的线路码猜测。

### 跨区线路判定（SFI 1E 公交）

跟踪 1.7.17 的 1E 记录到线路派发：初始交易地区是第 32–33 字节，第二地区是第 36–37 字节（均从 0 起算，BCD），并不把第二地区直接当交易地。已接 11 种条件：包括北京 1000 且线路第 9–11 位为 `900` 才切保定／雄安 1340、4910 + 3160 切泰兴 3163、2380 + 3610 切巢湖 3615。原始地区码和其他卡记录不改；只有目标解析成功时使用目标线路规则。未完成的条件包括 3050/3052 依赖卡片或设备上下文的改派，以及尚无适用公交解析器的目标地区。不要把只用于轨道类别的判断套到公交。

## 行程 Logo 补充

以下只用于标识对应交通系统；官网或百科出处不代表获授开源授权。上海公交无全市共用键，不拿单一公交公司的标志代表全市。

- 1121 [天津地铁](https://en.wikipedia.org/wiki/Tianjin_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/commons/thumb/f/f2/TianjinMetro.svg/120px-TianjinMetro.svg.png)）
- 3020 [无锡地铁](https://en.wikipedia.org/wiki/Wuxi_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/0/0f/Wuxi_Metro_logo.svg/120px-Wuxi_Metro_logo.svg.png)）
- 3030 [徐州地铁](https://zh.wikipedia.org/wiki/%E5%BE%90%E5%B7%9E%E5%9C%B0%E9%93%81)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/f/f0/Xuzhou_Metro_New_Logo_with_char.svg/250px-Xuzhou_Metro_New_Logo_with_char.svg.png)）
- 3310 [杭州地铁](https://en.wikipedia.org/wiki/Hangzhou_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/7/70/Hangzhou_Metro_logo.svg/120px-Hangzhou_Metro_logo.svg.png)）
- 3320 [宁波轨道交通](https://en.wikipedia.org/wiki/Ningbo_Rail_Transit)（[图片来源](https://upload.wikimedia.org/wikipedia/en/b/bf/Ningbo_Metro_Logo.png)）
- 3370 [绍兴轨道交通](https://zh.wikipedia.org/wiki/%E7%BB%8D%E5%85%B4%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/1/14/Shaoxing_Rail_Transit.png/250px-Shaoxing_Rail_Transit.png)）
- 3380 [金华轨道交通](https://zh.wikipedia.org/wiki/%E9%87%91%E5%8D%8E%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/0/0e/%E9%87%91%E5%8D%8E%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A.png/250px-%E9%87%91%E5%8D%8E%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A.png)）
- 3450 [台州轨道交通 S1](https://en.wikipedia.org/wiki/Taizhou_Rail_Transit)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/a/a9/Taizhou_Rail_Transit_Logo.svg/120px-Taizhou_Rail_Transit_Logo.svg.png)）
- 3750 [宁滁线](https://zh.wikipedia.org/wiki/%E5%AE%81%E6%BB%81%E5%9F%8E%E9%99%85%E9%93%81%E8%B7%AF)（[图片来源](https://thumb.wikimedia.org/wikipedia/commons/thumb/c/c6/Nanjing-Chuzhou_Line_logo.svg/250px-Nanjing-Chuzhou_Line_logo.svg.png)）
- 4520 [青岛地铁](https://en.wikipedia.org/wiki/Qingdao_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/0/0b/Qingdao_Metro.svg/120px-Qingdao_Metro.svg.png)）
- 4930 [洛阳轨道交通](https://en.wikipedia.org/wiki/Luoyang_Subway)（[图片来源](https://upload.wikimedia.org/wikipedia/en/6/6f/Luoyang_Subway_logo.png)）
- 5210 [武汉地铁](https://commons.wikimedia.org/wiki/File:Wuhanmetrosmalllogo.png)（[图片来源](https://upload.wikimedia.org/wikipedia/commons/d/d9/Wuhanmetrosmalllogo.png)）
- 5880 [佛山地铁](https://en.wikipedia.org/wiki/Foshan_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/8/89/FMetro.svg/120px-FMetro.svg.png)）
- 6020 [东莞轨道交通](https://zh.wikipedia.org/wiki/%E4%B8%9C%E8%8E%9E%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/2/22/DGRTlogoSQ.svg/250px-DGRTlogoSQ.svg.png)）
- 6510 [成都轨道交通](https://www.chengdurail.com/)（[图片来源](https://www.chengdurail.com/images/logo.png)）
- 7010 [贵阳轨道交通](https://zh.wikipedia.org/wiki/%E8%B4%B5%E9%98%B3%E8%BD%A8%E9%81%93%E4%BA%A4%E9%80%9A)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/c/ce/GuiyangMetro.png/250px-GuiyangMetro.png)）
- 7310 [昆明轨道交通](https://en.wikipedia.org/wiki/Kunming_Metro)（[图片来源](https://thumb.wikimedia.org/wikipedia/en/thumb/1/1d/Kunming_Rail_Transit_logo.svg/120px-Kunming_Rail_Transit_logo.svg.png)）
- B1000 [北京公交](https://www.bjbus.com/)（[图片来源](https://www.bjbus.com/images/logo.jpg?20170713102916)）
- B3310 [杭州公交](https://zh.wikipedia.org/wiki/%E6%9D%AD%E5%B7%9E%E5%B8%82%E5%85%AC%E5%85%B1%E4%BA%A4%E9%80%9A%E9%9B%86%E5%9B%A2)（[图片来源](https://thumb.wikimedia.org/wikipedia/commons/thumb/9/99/%E6%9D%AD%E5%B7%9E%E5%B8%82%E5%85%AC%E5%85%B1%E4%BA%A4%E9%80%9A%E9%9B%86%E5%9B%A2%E6%9C%89%E9%99%90%E5%85%AC%E5%8F%B8%E6%A0%87%E5%BF%97.svg/250px-%E6%9D%AD%E5%B7%9E%E5%B8%82%E5%85%AC%E5%85%B1%E4%BA%A4%E9%80%9A%E9%9B%86%E5%9B%A2%E6%9C%89%E9%99%90%E5%85%AC%E5%8F%B8%E6%A0%87%E5%BF%97.svg.png)）
- B5210 [武汉公交](https://zh.wikipedia.org/wiki/%E6%AD%A6%E6%B1%89%E5%85%AC%E4%BA%A4%E9%9B%86%E5%9B%A2)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/6/65/%E6%AD%A6%E6%B1%89%E5%85%AC%E4%BA%A4%E5%85%AC%E5%8F%B8.png/250px-%E6%AD%A6%E6%B1%89%E5%85%AC%E4%BA%A4%E5%85%AC%E5%8F%B8.png)）
- B5810 [广州公交集团](https://zh.wikipedia.org/wiki/%E5%B9%BF%E5%B7%9E%E5%85%AC%E4%BA%A4%E9%9B%86%E5%9B%A2)（[图片来源](https://thumb.wikimedia.org/wikipedia/zh/thumb/8/80/GPT_Logo.jpg/250px-GPT_Logo.jpg)）
- BRT3380 金华BRT：用户提供的金华快速公交线路走向示意图（左上角图案），本项目矢量重绘。仅适用于金华 BRT 自动售货机，不代用金华公交或金华轨道标志。

- B3380 金华公交：采用用户提供的青绿色圆形标志，与 BRT3380 单独区分。

- 行程图标仅保留各标志的独立图形，不重复嵌入独立中英文字标。3750 宁滁线改用[滁州轨道标志图形](https://zh.wikipedia.org/wiki/File:%E6%BB%81%E5%B7%9E%E8%BD%A8%E9%81%93logo.jpg)。

### 交易页系统标志与类型图标（1.0.39 / 152 后工作稿）

- 厦门BRT：按[厦门快速公交车辆实拍](https://commons.wikimedia.org/wiki/File:%E5%8E%A6%E9%97%A8%E5%BF%AB%E9%80%9F%E5%85%AC%E4%BA%A4(BRT)_%E9%87%91%E9%BE%99_XMQ6180G_%E7%AC%AC%E4%B8%80%E7%A0%81%E5%A4%B4_(31343633867).jpg)上的橙色字标重绘；这是车身用标，不宣称是单独取得的现行官方 VI 文件。
- 杭海城际：使用独立的红椭圆、白色 H [标志参考](https://logo9.net/works/9227.html)，按字典识别到杭海城际才启用。
- 上海磁浮：使用[上海磁浮运营方 Logo 的公开 SVG](https://commons.wikimedia.org/wiki/File:SMT_logo.svg)转换成透明 PNG（该源标为 PD-textlogo/Trademarked），只对磁浮线生效。
- 台州 S1、宁滁线、金华BRT等已有对应标志时沿用原资产；其他已识别系统若缺独立标志，不套用同城地铁或公交品牌。
- 类型小图标与系统品牌分开。便利店、加油站只允许由可靠的商户类型触发，不能把同名公交站当作商户；现有样本可验证的是金华BRT的售货机映射。

- 交联面条站复制按钮：标识取自 [官网页眉 Logo](https://www.tunionfans.com/template/wekei_free_10/images/logo.png) 左侧的圆形 TUF 图案；仅用于标注复制格式，不代表官方集成，不向本站发送数据。

- 复制专用系统名用 [交联面条站高级查询](https://www.tunionfans.com/record/choose.php) 收单城市下拉核对，与应用显示名称独立。例如厦门BRT对应「厦门快速公交」，天津地铁对应「天津轨道交通」。未核对的类型不猜测；同城已有选项时由用户选，未收录允许留空。

### 公交补漏：徐州及原始字段枚举

- 徐州 3030 的完整线路字段按第 9–12 字符派发：沛县 0060、邳州 0100、城区 0001–0009（含游、附、支、快）。未知标识不推断线路名称；短记录继续走旧数字回退。
- 蚌埠 3630 接入环线 9001、怀远标记和常规取位。另回查固定分支，追加 18 个地区的 87 个原始字段精确条件（含原值经映射后仍为数字的线路），例如太原、晋中、南京和海口。重合的既有项目规则不重复写，数值结果按公交展示惯例加「路」。
- 只有原始条件和结果均能验证的规则进入本批；需要未确认的运营方、卡片或设备上下文的分支不猜测。
