#import "MGStrings.h"

#import "MGCore.h"
#import "MGSettings.h"

static NSDictionary *g_strings, *g_english;
static NSString *g_language;

static NSDictionary *load(NSString *name)
{
    NSString *path = [MGMeglerFolder() stringByAppendingPathComponent:[@"strings" stringByAppendingPathComponent:name]];
    NSData *data = [NSData dataWithContentsOfFile:path];
    id json = data ? [NSJSONSerialization JSONObjectWithData:data options:0 error:NULL] : nil;
    return [json isKindOfClass:[NSDictionary class]] ? json : @{};
}

/* Megler's file of the language, with the iOS shell's own words over it. */
static NSDictionary *language_strings(NSString *lang)
{
    NSMutableDictionary *d = [load([lang stringByAppendingPathExtension:@"json"]) mutableCopy];
    [d addEntriesFromDictionary:load([NSString stringWithFormat:@"ios.%@.json", lang])];
    return d;
}

/* The language Megler has that is closest to the user's choice, or to the device's: "pt-BR" itself, else "pt", else English. */
static NSString *pick_language(void)
{
    NSArray *have = @[ @"de", @"en", @"es", @"fr", @"pt-BR", @"ru", @"vi", @"zh-CN" ];
    NSString *chosen = MGSettingGet(@"megler.language", nil), *want, *base;
    if (!chosen.length || [chosen isEqualToString:@"phone"]) {
        NSArray *langs = [NSLocale preferredLanguages];
        want = langs.count ? langs[0] : @"en";
    } else {
        want = chosen;
    }
    want = [want stringByReplacingOccurrencesOfString:@"_" withString:@"-"];
    if ([have containsObject:want]) return want;
    /* (iOS 6 says Chinese as zh-Hans: Megler's Simplified Chinese is zh-CN.) */
    if ([want hasPrefix:@"zh-Hans"]) return @"zh-CN";
    base = [want componentsSeparatedByString:@"-"][0];
    for (NSString *h in have)
        if ([[h componentsSeparatedByString:@"-"][0] isEqualToString:base]) return h;
    return @"en";
}

static void ensure_loaded(void)
{
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        g_language = pick_language();
        g_english = language_strings(@"en");
        g_strings = [g_language isEqualToString:@"en"] ? g_english : language_strings(g_language);
    });
}

NSString *MGStringsLanguage(void)
{
    ensure_loaded();
    return g_language;
}

NSString *MGT(NSString *key)
{
    id s;
    ensure_loaded();
    s = g_strings[key];
    if (![s isKindOfClass:[NSString class]] || ![s length]) s = g_english[key];
    return [s isKindOfClass:[NSString class]] && [s length] ? s : key;
}

NSString *MGTf(NSString *key, NSDictionary *values)
{
    NSMutableString *s = [MGT(key) mutableCopy];
    for (NSString *name in values)
        [s replaceOccurrencesOfString:[NSString stringWithFormat:@"{%@}", name] withString:[values[name] description] options:0
                                range:NSMakeRange(0, s.length)];
    return s;
}
