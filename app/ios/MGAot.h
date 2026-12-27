#import <UIKit/UIKit.h>
/*
 * A Java app's code compiled on the device before the app is first started, as Android's installd does it at an install and
 * Megler for Windows 10 Mobile out of sight after one (docs/ART-PLAN.md, megler_compile_ahead_only). Here it is done in front, in
 * the app's own process, with a page that says how far it is: iOS gives a process out of sight ten minutes and little of the
 * processor's time, and an app of Reddit's size wants more of both. The process then ends and the app starts in a new one.
 *
 * Only where the app runs on ART (the flag art). A compile that fails or that iOS cuts off does not keep the app from starting: the
 * core counts them, compiles lighter after two and not at all after four (artvm/mg_aot.h).
 */
/* Whether `package`'s code is to be compiled before it starts: it never was, or the core said so at its last start. */
BOOL MGAotWanted(NSString *package);
/* The core told, before megler_run, that this process compiles alone, and the page laid over `view`. */
void MGAotBegin(NSString *package, NSString *label, UIView *view);
/* Whether this process is one that compiles; and its end, however it came: the app is started again, to run this time. */
BOOL MGAotRunning(void);
void MGAotEnded(NSString *how);
