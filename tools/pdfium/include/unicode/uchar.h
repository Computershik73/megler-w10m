/*
 * Megler: the seven of ICU's functions that PDFium asks about a character (core/fxcrt/fx_extension.h), for the letters of European
 * languages: it reads a file's keywords, colour names and links with them, no page's text is drawn by them.
 */
#ifndef MEGLER_PDFIUM_UCHAR_H_
#define MEGLER_PDFIUM_UCHAR_H_

#include <stdint.h>

typedef int32_t UChar32;
typedef int8_t UBool;

static inline UChar32 u_tolower(UChar32 c) {
  if (c < 0x80) return c >= 'A' && c <= 'Z' ? c + 32 : c;
  if ((c >= 0xC0 && c <= 0xDE && c != 0xD7) || (c >= 0x391 && c <= 0x3A9 && c != 0x3A2) || (c >= 0x410 && c <= 0x42F)) return c + 32;
  if (c >= 0x400 && c <= 0x40F) return c + 80;
  if ((c >= 0x100 && c <= 0x137 && c != 0x130 && c != 0x131) || (c >= 0x14A && c <= 0x177) || (c >= 0x460 && c <= 0x481) || (c >= 0x48A && c <= 0x4BF) || (c >= 0x4D0 && c <= 0x52F)) return c | 1;
  return c;
}
static inline UChar32 u_toupper(UChar32 c) {
  if (c < 0x80) return c >= 'a' && c <= 'z' ? c - 32 : c;
  if ((c >= 0xE0 && c <= 0xFE && c != 0xF7) || (c >= 0x3B1 && c <= 0x3C9 && c != 0x3C2) || (c >= 0x430 && c <= 0x44F)) return c - 32;
  if (c >= 0x450 && c <= 0x45F) return c - 80;
  if ((c >= 0x100 && c <= 0x137 && c != 0x130 && c != 0x131) || (c >= 0x14A && c <= 0x177) || (c >= 0x460 && c <= 0x481) || (c >= 0x48A && c <= 0x4BF) || (c >= 0x4D0 && c <= 0x52F)) return c & ~1;
  return c;
}
static inline UBool u_islower(UChar32 c) { return u_toupper(c) != c || c == 0xDF; }
static inline UBool u_isupper(UChar32 c) { return u_tolower(c) != c; }
static inline UBool u_isdigit(UChar32 c) { return c >= '0' && c <= '9'; }
/* (Past Latin-1 every script's: letters, but for the punctuation, the spaces, the signs and the private characters.) */
static inline UBool u_isalpha(UChar32 c) {
  if (c < 0x80) return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
  if (c < 0x100) return c == 0xAA || c == 0xB5 || c == 0xBA || (c >= 0xC0 && c != 0xD7 && c != 0xF7);
  return !(c >= 0x2000 && c <= 0x2BFF) && !(c >= 0x3000 && c <= 0x3004) && !(c >= 0x3008 && c <= 0x3020) && !(c >= 0xD800 && c <= 0xF8FF) && !(c >= 0xFF00 && c <= 0xFF20);
}
static inline UBool u_isalnum(UChar32 c) { return u_isalpha(c) || u_isdigit(c); }
static inline UBool u_isspace(UChar32 c) {
  return (c >= 9 && c <= 13) || (c >= 0x1C && c <= 0x20) || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000;
}

#endif
