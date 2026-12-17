# 交联指南 1.0.37 · IIN 规则对照

本文件与 reference/original/交联指南-IIN对照表-含卡面名称.xlsx 第 2 至 37 行对应。表头、两端说明、实现及用例同步维护。入口限制既包括数据行预先关联的入口，也包括读卡时对应用和号段的检查。

表内 ids 为入口编号，extra 为需要实读应用证据的备选入口，human 和 humanExtra 用于通用人社匹配。catalogOnly 表示仅供名称和区划查阅。入口编号可在 rules 的 meta 中查到 AOSP 原表行号。

## A2　读卡顺序   |   先用前 8 位 IIN 定位卡名范围，按 1 至 4 判断。仅当特征不能唯一确定卡名时，才用第 5 条的细分号段兜底。
- A 列 IIN、B 列机构代码、C 列号段、D 列卡名、E 列区划、F 列卡面名称。卡号无法确定卡名时，才按实读机构代码精确匹配。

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

- 详情只列其他应用。交通部、住建部及有详情的钱包可切换。其他住建部仅作文字提示，不补读、不点击，有标准住建部时隐藏。
- 住建部先读 9F0C，缺失时用 SFI 15。城市取字节 2–3，序列号取 12–19。通用 MF 05 须关联发行方、城市、序列号后取 16–17 作卡种。偏移从 0 起。
- 上海仅住建部时保留 16 位十六进制序列号。同次读到有效交联卡号时用 20000 加交联卡号末 13 位。无独立卡种时保留序列号中段原码。住建部 0001 显示 0001(普通卡)，其他已读原码加 (未知卡种)。
- 青岛 2660000100 后 6 位十六进制转为 8 位十进制，前加 26600001。杭州双标的住建部序列号以 4880 开头时将其替换为 3100。号码不足位补前导零。
- 住建部按城市邮编匹配品牌及参考渠道，共用代码结合已知序列号前缀区分。天津公交无渠道，备注“天津住建部充值渠道与天津交联不同，暂未收录”。

- 微信端　nfc.js · extractAidFromFci / catOfAid
- Android　CardSignals.kt · fidAid / classify
- 模拟 84、4F、嵌套字段、其他应用和不完整响应。
- 版本 133 仅对选中成功的标准 AID A00000000386980701 增加独立详情。补读不增加应用计数，也不单独触发 NFC-F。
- 微信端见 utils/city-union.js，Android 端见 CityUnionInfo.kt。优先读取 FCI 的 9F0C，缺失或无效时用 SFI 0x15 的 30 字节数据。以 0 为起点，字节 2–3 是城市代码，12–19 是应用序列号。上海序列号中的 16–17 只作未确认的原文提示。
- 选择 MF 后读 SFI 0x05。通用发行布局用 8–15 对照序列号、16–17 取卡种。发行方、城市和序列号可关联才取值。杭州样本为 1700（未知卡种），文件缺失显示“—”。上海、昆山、大连使用独立布局，不套用通用卡种偏移。
- 上海双标仅用同次实读的交联号码取末 13 位，保留前导零。无有效交联卡号时不换算。
- 余额取 805C，透支限额取 8050 成功响应中从 0 起算的字节 6–8，单位为分。限额为零、FFFFFF 或响应无效时隐藏括号。余额读取失败显示“—”。
- 自版本 135 起，天津住建部卡 3000 显示“天津公交”，渠道为 0 条，备注为“天津住建部充值渠道与天津交联不同，暂未收录”。天津交联 31049102 保留原规则。
- 其他已配置城市按邮编前四位匹配卡名和交联主卡渠道，上海 2000 对应 31047700。按邮编前四位暂配青岛 2660 对应 31049304、南昌 3300 对应 31047300、哈尔滨 1500 对应 31049702，待实卡核对。城市未知或两处城市代码冲突时不自动匹配。应用序列号不作为 IIN。

## A10　2.2  岭南通、深圳通、苏州通、澳门通、龙城通、数字人民币、八达通按种类计数。银联选中合计一类，分借记、贷记及准贷记。目录列出但确认不存在标假银联，选中无卡号标空银联。拒绝访问、通信失败均不推断假银联。

- 先读 A。香港 IIN 31048500、深圳 310487040260、已选中岭南通或深圳通时静默补探 F，失败保留 A 结果。微信 iOS 仅用 ISO-DEP。
- PPSE 命中项列在名称下一行。日志保留名称、AID、优先级、选择状态和异常原因。检查 6F、84、A5、BF0C、61 结构与 4F、50、87、可选内核标识、重复项和实际应用。
- 交通部缺少目录或钱包、目录结构错误、声明与实际明确矛盾时追加 (异常) 并标红。电子现金可选，通信失败不判异常。

- 微信端　card-signals.js · classify
- Android　CardSignals.kt · classify
- 选中的银联应用合计一类。各应用单独显示银行名、普通银联或空银联。仅在 PPSE 中列出且实际确认不可选择时标为假银联，拒绝访问时保留原备注并追加提示。
- Android 首轮只开 NFC-A，微信先走 ISO-DEP。交通联合钱包 IIN 为 31048500、深圳细分号段为 31048704 + 0260、选中岭南通 PAY.APPY 或 PAY.TICL、确认深圳通应用，任一命中则静默补读 NFC-F。微信 iOS 仍只走 ISO-DEP。F 失败或 5 秒超时保留 A 端结果。没有交通联合卡号也可显示岭南通。
- 岭南通在 PAY.APPY 下读文件 15。去除状态字后按零基偏移解析，11～15 为十位 BCD 卡面号，49 为发卡地，58～59 为卡种。16～17 为原卡类型，仅保留在开发日志中。卡种 0300、5600、5900 分别为普通卡、学生卡、旅游日票。已知卡种编码未收录时标记未知，字段缺失显示横线。省级 80 和未知发卡地均显示“岭南通”。PAY.TICL 钱包余额以分计，两个应用独立处理。
- 钱包详情的地区品牌不决定充值渠道。岭南通使用广州交联主卡 31048703，八达通使用香港交联 31048500。交联页仍按本次实读卡号、特征及限制匹配。详情切换不重新读卡。
- PPSE 解析见 PpseInfo.kt、CardSignals.kt 与 card-signals.js。仅消费已读到的目录和选择状态，金融响应继续隐藏。
- 微信端见 utils/local-wallets.js，Android 端见 LocalWallets.kt。以应用名、目录返回的 84 或 4F、文件特征识别深圳通、苏州通、澳门通、龙城通、武汉通、武汉地铁、厦门、重庆、亿通行和支付宝公交卡等。无已读钱包时补查北京、成都、绵阳、ETC、南京及宁镇淮扬、扬州等布局。只显示有有效号码或余额的地方钱包。未知卡种保留已读编码，未读到的字段显示横线。
- 两端 transit-regions 中 cities 每项为城市、品牌、参考渠道 IIN，local 为卡名、城市、参考渠道 IIN。城市与交联渠道按对应关系引用，未收录时不套用其他城市。详情中的「其他应用」合并重复住建部标签，已读取详情的应用可切换，仅探测到的应用显示为文字。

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

- 电子现金实际选中显示“有”，PPSE 列出但明确不可选择显示“假”，确认不存在显示“无”，证据不足显示“—”。假电子现金不算双应用，也不据此认定申城通。
- 交通部优先使用有效的 805C050210 实际余额减已透支金额，否则用 805C000204 可用余额减透支额度。额度取综合查询末 4 字节，缺失时取 8050 字节 6–8。
- 金额按分计算，允许负数，仅正额度显示括号，读取失败显示“—”。住建部只标注额度，八达通按原规则。

- 微信端　card-signals.js · classify / search.js · levels
- Android　CardSignals.kt · classify / SearchEngine.kt · levels
- 比对 DF00 取值和电子现金应用。

## A17　查询、兜底及显示

## A18　5  关键词先查 IIN 表卡名、区划或号码。入口、支付方式、分类和起充金额可反查关联卡名，再按卡名匹配原表渠道。完整卡名优先。纯数字 4 至 7 位可按 IIN 或号段检索，起充金额和区划按对应条件匹配。相同卡名、IIN 及入口去重。重庆区县选择先匹配重庆城卡的对应区县号段，无对应行则显示重庆通卡。
- B 列 114514 为未入网，优先于 C 列，搜索和实读均隐藏。仅 C 列 114514 为未发卡，仅实读匹配 IIN 或机构代码时显示。114514 不作为号段。
- 输入 114514 后点 NFC，开发者模式持续至退出应用。仅此模式下再搜索 114514 可查看两类记录。搜索本身不开启模式。978 和 438 点 NFC 仅本次读卡有效。

- 微信端　search.js · searchChannels / resolveKeyword
- Android　SearchEngine.kt · search / resolveKeyword
- 逐行核对卡名、IIN、入口反查和地区参数。

## A19　5.1  卡号前 8 位匹配 IIN，细分号段按文本保留前导零，取最长前缀。手输不能区分时显示共同主卡名或默认主卡名（优先黄底无号段行）。不得按卡号猜上海单标细分。

- 微信端　search.js · matchIinTable / longestPrefix
- Android　SearchEngine.kt · matchIinTable
- 比较手输、特征优先、细分号段、候选共有渠道和未知 IIN。

## A20　5.2  读卡时仅在特征不能判定时比较兼容行的细分号段。仍有歧义则保留已知特征，在卡名后加 -未定，只返回候选共有渠道。已确定卡名的读卡结果不再用号段重判。
- 交通部钱包 9F0C 不完整时补读 SFI 15。发卡机构标识共 8 字节，按本表取开头 4 字节的 8 位数字，保留前导零。没有精确匹配时保留原未定或未知结果。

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

## A23　渠道适用范围与结果备注

## A24　6  用已确定的卡名关联原表入口。入口限定号段只筛选渠道，不回写卡名。无适用渠道时保留卡名。原表暂停、风险、费用和操作说明原样提示。

- 读卡成功时，即使 0 条渠道也保留“查看匹配渠道”。交通部保留对应 IIN 结果并显示“暂未收录适用渠道”。其他标准无渠道时打开空列表。手动搜索仅查交通部。
- 切换应用按各自渠道展示，不重复读卡。岭南通参考广州交联，八达通参考香港交联，住建部参考对应城市交联。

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

- 交通部卡种 01 正常、00 红色，其余黄色。互通卡种 0001 正常、0000 红色，其余黄色。8050 算法标识非 00 标红。只改变内容字体颜色，缺失值和读取错误不着色。

- 微信端　pages/index/index.js · cardTypeText
- Android　MainActivity.kt · cardTypeText
- 按两端卡类表和自定义范围核对。

## A35　7  卡名没有完整体现区划时，备注追加「IIN+号段对应区划」。读卡无其他备注时默认附“仅供参考”。

- 银联 AID 选择被拒、响应截断或日志为 ERR 时，在原备注(含“仅供参考”)末尾追加一次“银联部分请以实际为准”。单独返回 6A82 不追加。
- 所有详情统一标注“卡序列号”。交通部名称行右侧可切换卡片名称和卡面名称，使用对应行的 F 列，仅保存最后选择的显示方式，跨读卡、重启沿用。匹配和渠道不变。读卡详情括号一律半角。无卡面名称时，人社用地名加“居民服务一卡通”，其他用地名加“交通一卡通”。
- 整理卡面名称时保留独立品牌。共用品牌加地区，如轩辕通·鹤壁。信阳用茶城通。忽略宣传语，发卡公司全名过长时用地名，必要时加公司简称。

- 微信端　search.js · rowOf，pages/index/index.js
- Android　SearchEngine.kt · rowOf，MainActivity.kt
- seg、append 与区划信息。faceName 仅切换卡片名称与卡面名称，保留原匹配结果。

## A36　8  金华区县在手输地名和区县选择时同样处理。婺城、金东显示金华(单标)、金华(双标)、金华(人社)、金华(金华银行)。

- 微信端　search.js · searchChannels
- Android　SearchEngine.kt · search
- 9 组区县选择、27 组文字输入及完整卡名优先。

## A37　8.1  金华其他区县只显示金华(人社)、金华(金华银行)。完整卡名如“金华义乌”仍按卡名直接查询。

- 微信端　search.js · searchChannels
- Android　SearchEngine.kt · search
- 9 组区县选择、27 组文字输入及完整卡名优先。
