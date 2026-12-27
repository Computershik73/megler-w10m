#import <Foundation/Foundation.h>
/*
 * Megler's words in the user's language: the W10M shell's own strings (app/Megler/strings/<language>.json, copied into
 * Megler.app/strings by tools/build-ios.sh), with the iOS shell's (app/ios/strings/ios.<language>.json) over them -- as
 * BlackBerry 10's library takes them, so that each platform says the same things the same way and a translation done once
 * serves all of them.
 *
 * The language: Settings' megler.language (a code of those Megler has, "phone" or none for the device's), else English.
 */
/* The text of `key`; English where the language has none, the key itself where English has none either. */
NSString *MGT(NSString *key);
/* The same with {name} placeholders filled from `values` (@{ @"app": @"AIDA64" } fills {app}). */
NSString *MGTf(NSString *key, NSDictionary *values);
/* The language chosen ("ru", "pt-BR"...). */
NSString *MGStringsLanguage(void);
