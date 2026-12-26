// Whether the processor has UDIV and SDIV (in Thumb code): what divide.S asks before each division. Until a library's
// initializers have run it says no, and the compiler's own division is used.
#include <stdint.h>
#include <sys/auxv.h>

extern "C" __attribute__((visibility("hidden"))) uint8_t megler_divides;
uint8_t megler_divides = 0u;

__attribute__((constructor)) static void MeglerAskWhetherItDivides() {
  constexpr unsigned long kIdivT = 1ul << 18;  // HWCAP_IDIVT
  megler_divides = (getauxval(AT_HWCAP) & kIdivT) != 0u ? 1u : 0u;
}
