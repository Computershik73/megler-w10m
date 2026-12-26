/* The same of one whose constructor does (Renderer, CRASH 3). */
#include <stdlib.h>

__attribute__((constructor)) static void die(void) { abort(); }
