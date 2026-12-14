# 交联指南 1.0.37 · IIN 规则对照

本文件与随附工作簿 IIN 对照表第 2 至 37 行对应。入口限制既包括数据行预先关联的入口，也包括读卡时对应用和号段的检查。

表内 ids 为入口编号，extra 为需要实读应用证据的备选入口，human 和 humanExtra 用于通用人社匹配。catalogOnly 表示仅供名称和区划查阅。入口编号可在 rules 的 meta 中查到 AOSP 原表行号。

## A2　读卡顺序   |   先用前 8 位 IIN 定位卡名范围，按 1 至 4 判断。仅当特征不能唯一确定卡名时，才用第 5 条的细分号段兜底。

- 微信端　search.js · matchIinTable
- Android　SearchEngine.kt · matchIinTable
- 先定位 IIN 组。identity 只接收表行和读卡特征。

## A3　1  人社与银行   |   选中 SSSE 即为人社，优先于银行。命中任一项后即确定卡名，不再用标识数、算法、电子现金或号段改名。

- 微信端　search.js · identity
- Android　SearchEngine.kt · identity
- SSSE、人社发卡地区、跨地映射及非人社排除。

## A4　1.1  人社在主卡名后加 (人社)。优先匹配表内对应的人社卡名。非人社卡跳过人社专属行及其号段。

- 微信端　search.js · identity
- Android　SearchEngine.kt · identity
- SSSE、人社发卡地区、跨地映射及非人社排除。

## A5　1.2  SSSE 先用发卡地区划，空时用初始化地区。异地按实际地区替换或追加地名括号，有对应本地子卡名时使用该行。

- 微信端　search.js · identity
- Android　SearchEngine.kt · identity
- SSSE、人社发卡地区、跨地映射及非人社排除。

## A6　1.3  选中银联应用后按 BIN 先查 8 位再查 6 位。命中银行后按表内联名卡或主卡名(银行)显示。未识别银行则继续。

- 微信端　nfc.js · extractPanFromFci / extractPanFromRecord，card-signals.js · classify
- Android　NfcReader.kt · readUnionBin，CardSignals.kt · binOf / recordBin / classify
- 各银联应用分别读取 BIN，先查 8 位再查 6 位。选择响应无前缀时补读至多 3 条记录。卡名优先采用人社，非人社沿用探测顺序中首个识别出的银行。

## A7　1.4  工行旅游卡、鄂尔多斯 70 周年纪念卡和智汇均不自动判断。智汇原行仅供文字及地区查询，卡号、号段、应用和银行均不推断智汇。原表备注保留，不据此过滤渠道。

- 微信端　search.js · catalogOnly
- Android　SearchEngine.kt · catalogOnly
- 保留原表文字与地区索引，取消号码及特征判定。原表渠道提示保留。

## A8　2  应用与标识   |   按成功选中的应用去重计数。交通部以外计数为 0、1、至少 2 时依次为单标、双标、三标。

- 微信端　card-signals.js · classify
- Android　CardSignals.kt · classify
- 同类应用去重。人社和仅在 PPSE 中出现的应用不计入标识数。

## A9　2.1  住建部 AID 01 计数。其他住建部 AID 或 FID 为其他住建部，不计数。FID 以响应 84 或 4F 的应用标识归类，交通部 FID 不额外计数。

- 微信端　nfc.js · extractAidFromFci / catOfAid
- Android　CardSignals.kt · fidAid / classify
- 模拟 84、4F、嵌套字段、其他应用和不完整响应。

## A10　2.2  岭南通、深圳通、苏州通、澳门通、龙城通、数字人民币、八达通按种类计数。选中的银联应用合计一类。PPSE 仅列出却选不到的标假银联，选中但无卡号内容的标空银联，区分借记、贷记及准贷记。

- 微信端　card-signals.js · classify
- Android　CardSignals.kt · classify
- 选中的银联应用合计一类。各应用单独显示银行名、普通银联或空银联。只在 PPSE 的 4F 字段列出且未选中的应用标为假银联。

## A11　2.3  同级优先满足全部标签且标签最多的行。可组合具体应用、住建、金融借记、数币、双应用或电子钱包。多项并列时保留共同特征，在兼容行内再按号段判断。

- 微信端　search.js · levels / identity
- Android　SearchEngine.kt · levels / identity
- 比对多标及组合应用，重名时取兼容行。

## A12　2.4  上海 31047700 单标专用。FID 1001 和 1002 必须都成功且各自返回交通部应用标识（前缀 A0000006320101），显示 上海(单标)-70，不要求电子现金。

- 微信端　card-signals.js · classify / search.js · identity
- Android　CardSignals.kt · classify / SearchEngine.kt · identity
- 上海 8 种组合和 6 组优先级，见上海单标页。

## A13　2.5  两项未同时命中时，能读出交通部电子现金显示 上海(单标)-申城通，否则显示 上海(单标)-疑似苹果。上海不判断虚拟卡排除。双标等其他卡种不参与此细分。

- 微信端　card-signals.js · classify / search.js · identity
- Android　CardSignals.kt · classify / SearchEngine.kt · identity
- 上海 8 种组合和 6 组优先级，见上海单标页。

## A14　3  算法   |   前级未命中时，按 DF00 选择表内算法对应卡名。

- 微信端　card-signals.js · classify / search.js · levels
- Android　CardSignals.kt · classify / SearchEngine.kt · levels
- 比对 DF00 取值和电子现金应用。

## A15　3.1  DF000100 为国际，DF000101 为国密，DF000102 为双算法。无 DF00 按国际处理。

- 微信端　card-signals.js · classify / search.js · levels
- Android　CardSignals.kt · classify / SearchEngine.kt · levels
- 比对 DF00 取值和电子现金应用。

## A16　4  双应用与电子钱包   |   选中交通部电子现金为双应用，否则为电子钱包。前级未命中时据此匹配，也可作多标的附加条件。

- 微信端　card-signals.js · classify / search.js · levels
- Android　CardSignals.kt · classify / SearchEngine.kt · levels
- 比对 DF00 取值和电子现金应用。

## A18　5  关键词先查 IIN 表卡名、区划或号码。入口、支付方式、分类和起充金额可反查关联卡名，再按卡名匹配原表渠道。完整卡名优先。纯数字 4 至 7 位可按 IIN 或号段检索，起充金额和区划按对应条件匹配。相同卡名、IIN 及入口去重。重庆区县选择先匹配重庆城卡的对应区县号段，无对应行则显示重庆通卡。

- 微信端　search.js · searchChannels / resolveKeyword
- Android　SearchEngine.kt · search / resolveKeyword
- 逐行核对卡名、IIN、入口反查和地区参数。

## A19　5.1  卡号前 8 位匹配 IIN，细分号段按文本保留前导零，取最长前缀。手输不能区分时显示共同主卡名或默认主卡名（优先黄底无号段行）。不得按卡号猜上海单标细分。

- 微信端　search.js · matchIinTable / longestPrefix
- Android　SearchEngine.kt · matchIinTable
- 比较手输、特征优先、细分号段、候选共有渠道和未知 IIN。

## A20　5.2  读卡时仅在特征不能判定时比较兼容行的细分号段。仍有歧义则保留已知特征，在卡名后加 -未定，只返回候选共有渠道。未知 IIN 不推测卡名。已确定卡名的读卡结果不再用号段重判。

- 微信端　search.js · matchIinTable / longestPrefix
- Android　SearchEngine.kt · matchIinTable
- 比较手输、特征优先、细分号段、候选共有渠道和未知 IIN。

## A21　5.3  未定备注在逗号后换行，显示下列两行。

- 微信端　pages/index/index.js · onNfcTap
- Android　MainActivity.kt · renderTransitPage
- 核对未定说明及换行。

## A22　该卡无法判断具体卡名， 请根据实际卡面确定

- 微信端　pages/index/index.js · onNfcTap
- Android　MainActivity.kt · renderTransitPage
- 核对未定说明及换行。

## A24　6  用已确定的卡名关联原表入口。入口限定号段只筛选渠道，不回写卡名。无适用渠道时保留卡名。原表暂停、风险、费用和操作说明原样提示。

- 微信端　search.js · rowOf / permits
- Android　SearchEngine.kt · rowOf / permits
- 原表入口与备注、渠道限定和无入口占位。

## A25　6.1  人社按仅限、除外、暂停和县级卡排除条件处理。河北社保卡限河北发卡，保定专属入口再限保定。嘉兴市民卡对应的两条入口仅限人社，保留原表 3 段限制。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A26　6.2  实施仅限单标、仅限双标、单标除外、双标除外及仅广州支持单标。上海注明申城通除外的两个入口仅排除 上海(单标)-申城通。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A27　6.3  某地市民卡发行范围限该地本级，适用于金华、义乌、滁州、白银等。下属区县卡排除。嘉兴按 6.1，绍兴按 6.4。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A28　6.4  仅限绍兴市民卡的入口只排除绍兴一卡通及绍兴下属区县市卡。绍兴、绍兴市民卡、绍兴(人社)均可用。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A29　6.5  仅限上海农商行工会卡的入口按上海农商行筛选并提示核实工会卡。仪征农商银行联名卡按银行判断。仅提示的旅游卡和纪念卡不作自动判断。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A30　6.6  依原表分别限制宜兴和江阴、南溪、德清长兴安吉、邹平，或仅限湖州与湖州南浔、许昌市辖区、北海钦州防城港贵港等指定范围。平湖、桐乡、海宁、义乌、江阴、南溪、环县、莒县交发、兰州轨道和公交专属入口按对应子卡名及原表号段关联。

- 微信端　iin-table.js · ids / human / extra，rules.js · meta
- Android　iin-table.json · ids / human / extra，rules.json · meta
- 按卡名预先关联入口，运行时检查原表限制。具体关联见“IIN 行与渠道”。

## A31　6.7  岭南通、深圳通应用限制按表内卡名或实读应用匹配，保留广州例外。原表要求虚拟卡排除或暂时无法写卡时仅依据明确标识，概率提示不作排除。

- 微信端　search.js · permits，rules.js · meta
- Android　SearchEngine.kt · permits，rules.json · meta
- 应用、明确的虚拟标记、入口号段和卡类 13。

## A32　6.8  要求含住建部应用的入口在读卡时需命中住建部或其他住建部。手输保留原表限制提示。

- 微信端　search.js · permits，rules.js · meta
- Android　SearchEngine.kt · permits，rules.json · meta
- 应用、明确的虚拟标记、入口号段和卡类 13。

## A33　6.9  按原表分别排除宝岛通 01、成都 00 及盘锦 310512100000 前缀。卡类 13 仅排除注明此条件的入口。

- 微信端　search.js · permits，rules.js · meta
- Android　SearchEngine.kt · permits，rules.json · meta
- 应用、明确的虚拟标记、入口号段和卡类 13。

## A34　6.10  卡类显示按 01 普通、02 学生、03 老人、04 爱心、05 军人、96 巡检、97–C8 自定义。暂停和测试状态按原表标注。

- 微信端　pages/index/index.js · cardTypeText
- Android　MainActivity.kt · cardTypeText
- 按两端卡类表和自定义范围核对。

## A35　7  细分号段唯一命中且卡名没有完整体现区划时，备注追加「IIN+号段 对应 区划」。读卡附“仅供参考”。

- 微信端　search.js · rowOf，pages/index/index.js
- Android　SearchEngine.kt · rowOf，MainActivity.kt
- seg、append 与区划信息。

## A36　8  金华区县在手输地名和区县选择时同样处理。婺城、金东显示金华(单标)、金华(双标)、金华(人社)、金华(金华银行)。

- 微信端　search.js · searchChannels
- Android　SearchEngine.kt · search
- 9 组区县选择、27 组文字输入及完整卡名优先。

## A37　8.1  金华其他区县只显示金华(人社)、金华(金华银行)。完整卡名如“金华义乌”仍按卡名直接查询。

- 微信端　search.js · searchChannels
- Android　SearchEngine.kt · search
- 9 组区县选择、27 组文字输入及完整卡名优先。
