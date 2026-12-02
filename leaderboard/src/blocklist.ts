// Built-in nickname blocklist. The admin can add more at runtime (stored in D1).
//
// "contains" words are blocked anywhere in a name, even with separators, leetspeak or
// stretched letters in between ("f.u.u.c.k", "sh1t"). "token" words are short or common
// inside harmless words ("ass" in "class", "cum" in "cucumber", "paki" in "Pakistan"), so
// they are blocked only as a whole word, or when they are the whole name once squashed.
//
// Deliberately not exhaustive: a determined player will find a way, which is what the
// admin hide and force-rename are for.

export type BlockMode = "contains" | "token";

const CONTAINS_EN = [
  // slurs
  "nigger", "nigga", "faggot", "retard", "tranny", "wetback", "chink", "kike", "beaner",
  "raghead", "towelhead", "sandnigger", "shemale",
  // hate
  "hitler", "kkk", "siegheil", "whitepower", "killallj", "gaschamber", "holocaust",
  // sexual and profane
  "fuck", "shit", "cunt", "bitch", "whore", "slut", "pussy", "asshole", "bastard", "dildo",
  "jizz", "penis", "vagina", "porn", "rapist", "cocksuck", "blowjob", "handjob", "bollock",
  "twat", "motherf", "orgasm", "sperm", "milf", "hentai", "pedophil", "paedophil", "molest",
  "incest", "bestiality", "killyourself", "masturbat", "erection", "clitor", "testicle",
];

const TOKEN_EN = [
  "ass", "arse", "anal", "anus", "cum", "cock", "dick", "tit", "tits", "boob", "boobs", "sex",
  "sexy", "rape", "piss", "wank", "prick", "fag", "fags", "spic", "gook", "coon", "paki",
  "dyke", "negro", "homo", "nazi", "nazis", "heil", "nude", "nudes", "xxx", "pedo", "kys",
  "fuk", "fck", "fcuk", "stfu", "wtf", "milfs", "horny", "slag", "skank", "knob", "jap",
];

// Simplified and Traditional Chinese, plus common pinyin and abbreviations.
const CONTAINS_ZH = [
  "操你", "草你", "肏", "屄", "屌", "傻逼", "傻屄", "傻b", "煞笔", "二逼", "装逼", "裝逼", "牛逼",
  "逼样", "他妈的", "他媽的", "你妈", "你媽", "草泥马", "草泥馬",
  "鸡巴", "雞巴", "机巴", "幹你", "干你娘", "幹你娘", "婊子", "贱人", "賤人", "贱货", "賤貨",
  "王八蛋", "狗日", "日你", "死全家", "去死", "白痴", "白癡", "智障", "脑残", "腦殘", "支那",
  "黑鬼", "阴道", "陰道", "阴茎", "陰莖", "做爱", "做愛", "强奸", "強姦", "性交", "卖淫", "賣淫",
  "妓女", "骚货", "騷貨", "狗娘养", "狗娘養", "机掰", "機掰", "雞掰", "靠北", "屁眼", "艹你",
  "caonima", "shabi", "nimabi", "wocao",
];

const TOKEN_ZH = ["nmsl", "cnm", "tmd", "sb", "nmb", "rnm", "艹"];

/** Names that would pass for staff. Blocked as tokens. */
const RESERVED = ["admin", "administrator", "moderator", "mod", "official", "staff", "system", "developer"];

export const BUILTIN_BLOCKLIST: Array<{ word: string; mode: BlockMode }> = [
  ...CONTAINS_EN.map((word) => ({ word, mode: "contains" as const })),
  ...CONTAINS_ZH.map((word) => ({ word, mode: "contains" as const })),
  ...TOKEN_EN.map((word) => ({ word, mode: "token" as const })),
  ...TOKEN_ZH.map((word) => ({ word, mode: "token" as const })),
  ...RESERVED.map((word) => ({ word, mode: "token" as const })),
];
