/*
 * Adversarial and fuzz tests for the untrusted inputs of the vendored SLIP-39
 * code: the word parser, the word-to-text encoder, the 10-bit packing of share
 * data, and the share decoder reached through slip39_combine. Built with
 * AddressSanitizer and UndefinedBehaviorSanitizer by tools/host-jni/native-test.sh.
 * Every input buffer is allocated at its exact size, so an out-of-bounds read or
 * write is reported. The word parser is checked against an independent oracle.
 *
 * Usage: slip39_fuzz_test [iterations]   (default 300)
 *        SLIP39_FUZZ_SEED=<n> selects another deterministic seed.
 */

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "bc-slip39.h"
#include "wordlist-english.h"

/* Not in the public headers. */
int decode_mnemonic(const uint16_t *mnemonic, uint32_t mnemonic_length, slip39_shard *shard);

#define MAX_WORDS 40
#define MAX_SHARES 16
#define GENERATE_BUFFER (16 * MAX_WORDS)

static int failures = 0;
static int reported = 0;

#define CHECK(cond, ...) do { \
    if(!(cond)) { \
        failures++; \
        if(reported++ < 25) { \
            fprintf(stderr, "FAIL %s:%d: ", __FILE__, __LINE__); \
            fprintf(stderr, __VA_ARGS__); \
            fprintf(stderr, "\n"); \
        } \
    } \
} while(0)

static uint64_t rng_state = 1;

static uint64_t next_u64(void) {
    rng_state ^= rng_state << 13;
    rng_state ^= rng_state >> 7;
    rng_state ^= rng_state << 17;
    return rng_state;
}

static uint32_t rnd(uint32_t n) {
    return n ? (uint32_t)(next_u64() % n) : 0;
}

static uint16_t rnd_word(void) {
    return (uint16_t)rnd(WORDLIST_SIZE);
}

static void rand_fill(uint8_t *buf, size_t len, void *ctx) {
    (void)ctx;
    for(size_t i = 0; i < len; ++i) buf[i] = (uint8_t)rnd(256);
}

static int is_letter(char c) {
    return c >= 'a' && c <= 'z';
}

/* Independent oracle for slip39_words_for_strings. Every maximal run of
 * lowercase letters is one token, empty runs included, and the first cap
 * tokens must each be exactly one wordlist entry. Returns the token count;
 * *bad is set when one of the first cap tokens is not a word. */
static uint32_t oracle_words_for_strings(const char *s, uint32_t cap, uint16_t *expected, int *bad) {
    uint32_t j = 0;
    const char *p = s;
    *bad = 0;
    while(*p) {
        const char *start = p;
        while(is_letter(*p)) p++;
        size_t len = (size_t)(p - start);
        if(j < cap) {
            int found = -1;
            for(int w = 0; w < WORDLIST_SIZE && found < 0; ++w) {
                if(strlen(wordlist[w]) == len && memcmp(wordlist[w], start, len) == 0) found = w;
            }
            if(found < 0) *bad = 1;
            else expected[j] = (uint16_t)found;
        }
        j++;
        while(*p && !is_letter(*p)) p++;
    }
    return j;
}

static const char separators[] = " ,.-_/:;\t\n0123456789";

static void put(char *buf, size_t *n, size_t cap, char c) {
    if(*n + 1 < cap) buf[(*n)++] = c;
}

/* Builds one adversarial input: real words, near misses, long runs around the
 * 256-letter boundary, separators, upper case and arbitrary non-NUL bytes. */
static void build_input(char *buf, size_t cap) {
    size_t n = 0;
    uint32_t parts = 1 + rnd(16);
    for(uint32_t k = 0; k < parts; ++k) {
        const char *word = wordlist[rnd(WORDLIST_SIZE)];
        size_t wl = strlen(word);
        switch(rnd(7)) {
        case 0:
            for(size_t c = 0; c < wl; ++c) put(buf, &n, cap, word[c]);
            break;
        case 1:
            for(uint32_t len = 1 + rnd(20); len; --len) put(buf, &n, cap, (char)('a' + rnd(26)));
            break;
        case 2: {
            char tmp[32];
            memcpy(tmp, word, wl);
            switch(rnd(3)) {
            case 0: tmp[rnd((uint32_t)wl)] = (char)('a' + rnd(26)); break;
            case 1: tmp[wl++] = (char)('a' + rnd(26)); break;
            default: if(wl > 1) wl--; break;
            }
            for(size_t c = 0; c < wl; ++c) put(buf, &n, cap, tmp[c]);
            break;
        }
        case 3:
            for(size_t e = 256 + rnd(8); e; --e) put(buf, &n, cap, (char)('a' + rnd(26)));
            for(size_t c = 0; c < wl; ++c) put(buf, &n, cap, word[c]);
            break;
        case 4:
            for(uint32_t s = 1 + rnd(3); s; --s) {
                put(buf, &n, cap, rnd(4) == 0 ? (char)(1 + rnd(255)) : separators[rnd(sizeof(separators) - 1)]);
            }
            break;
        case 5:
            for(uint32_t len = 1 + rnd(6); len; --len) put(buf, &n, cap, (char)('A' + rnd(26)));
            break;
        default:
            for(size_t c = 0; c < wl; ++c) put(buf, &n, cap, word[c]);
            put(buf, &n, cap, separators[rnd(sizeof(separators) - 1)]);
            break;
        }
    }
    buf[n] = '\0';
}

static void fuzz_parser(uint32_t iterations) {
    static char buf[8192];
    for(uint32_t it = 0; it < iterations; ++it) {
        build_input(buf, sizeof(buf));
        size_t len = strlen(buf);
        char *input = malloc(len + 1);
        memcpy(input, buf, len + 1);

        uint32_t cap = rnd(MAX_WORDS + 1);
        uint16_t *got = malloc((cap ? cap : 1) * sizeof(uint16_t));
        uint16_t *want = malloc((cap ? cap : 1) * sizeof(uint16_t));
        int bad = 0;
        uint32_t count = oracle_words_for_strings(input, cap, want, &bad);
        uint32_t result = slip39_words_for_strings(input, got, cap);
        uint32_t expected = bad ? (uint32_t)-1 : count;
        CHECK(result == expected, "parse of a %zu byte input returned %u, expected %u (capacity %u)",
              len, result, expected, cap);
        if(!bad && result != (uint32_t)-1) {
            for(uint32_t k = 0; k < cap && k < result; ++k) {
                CHECK(got[k] == want[k], "parse word %u was %u, expected %u", k, got[k], want[k]);
            }
        }
        free(got);
        free(want);
        free(input);
    }
}

/* A run of 256 letters followed by a word is not that word. The parser's
 * letter counter is 8 bits wide, so the counter wraps and the last letters of
 * the run are read as the word. */
static void regression_long_tokens(void) {
    char token[300];
    for(int w = 0; w < WORDLIST_SIZE; ++w) {
        size_t wl = strlen(wordlist[w]);
        memset(token, 'x', 256);
        memcpy(token + 256, wordlist[w], wl);
        token[256 + wl] = '\0';
        uint16_t words[4];
        uint32_t result = slip39_words_for_strings(token, words, 4);
        CHECK(result == (uint32_t)-1, "%zu letter token ending with \"%s\" parsed as %u words",
              256 + wl, wordlist[w], result);
    }
}

static void fuzz_word_lookup(uint32_t iterations) {
    for(int w = 0; w < WORDLIST_SIZE; ++w) {
        CHECK(slip39_word_for_string(wordlist[w]) == w, "word \"%s\" does not map to %d", wordlist[w], w);
    }
    for(uint32_t it = 0; it < iterations; ++it) {
        char s[24];
        if(rnd(2)) {
            size_t len = rnd(12);
            for(size_t i = 0; i < len; ++i) s[i] = (char)('a' + rnd(26));
            s[len] = '\0';
        } else {
            strcpy(s, wordlist[rnd(WORDLIST_SIZE)]);
            size_t l = strlen(s);
            if(rnd(2)) {
                s[rnd((uint32_t)l)] = (char)('a' + rnd(26));
            } else {
                s[l] = (char)('a' + rnd(26));
                s[l + 1] = '\0';
            }
        }
        int expected = -1;
        for(int w = 0; w < WORDLIST_SIZE && expected < 0; ++w) {
            if(strcmp(s, wordlist[w]) == 0) expected = w;
        }
        int got = slip39_word_for_string(s);
        CHECK(got == expected, "lookup of \"%s\" returned %d, expected %d", s, got, expected);
    }
}

/* Every 16-bit value must render either its word or the empty string, and
 * no index outside the wordlist may be read. */
static void check_string_for_word_range(void) {
    for(int32_t w = -32768; w <= 32767; ++w) {
        const char *s = slip39_string_for_word((int16_t)w);
        if(w >= 0 && w < WORDLIST_SIZE) {
            CHECK(strcmp(s, wordlist[w]) == 0, "word %d rendered as \"%s\"", (int)w, s);
        } else {
            CHECK(s[0] == '\0', "out of range word %d rendered as \"%s\"", (int)w, s);
        }
    }
}

static void fuzz_strings_for_words(uint32_t iterations) {
    for(uint32_t it = 0; it < iterations; ++it) {
        uint32_t n = rnd(MAX_WORDS + 1);
        uint16_t *words = malloc((n ? n : 1) * sizeof(uint16_t));
        int all_valid = 1;
        size_t total = 0;
        for(uint32_t k = 0; k < n; ++k) {
            words[k] = rnd(4) == 0 ? (uint16_t)next_u64() : rnd_word();
            if(words[k] >= WORDLIST_SIZE) all_valid = 0;
            else total += strlen(wordlist[words[k]]);
        }
        char *s = slip39_strings_for_words(words, n);
        if(all_valid) {
            uint16_t back[MAX_WORDS];
            uint32_t m = slip39_words_for_strings(s, back, MAX_WORDS);
            CHECK(m == n, "%u words rendered and parsed back as %u words", n, m);
            if(m == n) {
                CHECK(memcmp(back, words, n * sizeof(uint16_t)) == 0, "%u words did not round trip", n);
            }
            CHECK(strlen(s) == total + (n ? n - 1 : 0), "rendered length %zu for %u words", strlen(s), n);
        }
        free(s);
        free(words);
    }
}

/* Splits random bytes into 10-bit words and back, for the secret sizes SLIP-39
 * uses (even, 16 to 32 bytes). Other sizes are refused by decode_mnemonic. */
static void fuzz_packing(uint32_t iterations) {
    for(uint32_t it = 0; it < iterations; ++it) {
        uint32_t size = 16 + 2 * rnd(9);
        uint8_t *data = malloc(size);
        for(uint32_t i = 0; i < size; ++i) data[i] = (uint8_t)rnd(256);
        uint32_t cap = (uint32_t)slip39_word_count_for_bytes(size);
        uint16_t *words = malloc(cap * sizeof(uint16_t));
        int32_t n = slip39_words_for_data(data, size, words, cap);
        CHECK(n >= 0 && (uint32_t)n <= cap, "%u bytes packed to %d words (capacity %u)", size, n, cap);
        if(n >= 0) {
            /* decode_mnemonic unpacks into a 32 byte buffer, so do the same here. */
            uint8_t *back = malloc(32);
            int32_t m = slip39_data_for_words(words, (uint32_t)n, back, 32);
            CHECK(m == (int32_t)size && memcmp(back, data, size) == 0,
                  "%u bytes did not round trip through %d words (returned %d)", size, n, m);
            free(back);
        }
        free(words);
        free(data);
    }
}

/* Random and partly valid words through decode_mnemonic: no out-of-bounds
 * read, and a success always yields a 16 to 32 byte even-length secret. */
static void fuzz_decode(uint32_t iterations) {
    for(uint32_t it = 0; it < iterations; ++it) {
        uint32_t L = rnd(MAX_WORDS + 1);
        uint16_t *w = malloc((L ? L : 1) * sizeof(uint16_t));
        for(uint32_t j = 0; j < L; ++j) w[j] = rnd_word();
        if(L >= 3 && rnd(2)) {
            uint8_t ext = (uint8_t)((w[1] >> 4) & 1);
            rs1024_create_checksum(w, L, ext);
        }
        slip39_shard shard;
        memset(&shard, 0, sizeof(shard));
        int rv = decode_mnemonic(w, L, &shard);
        if(rv >= 0) {
            CHECK(rv == shard.value_length && rv >= 16 && rv <= 32 && (rv % 2) == 0,
                  "decode of %u words returned %d with length %u", L, rv, shard.value_length);
        }
        free(w);
    }
}

typedef struct {
    uint32_t words;                 /* words per share as generated */
    uint32_t total;                 /* number of shares */
    uint16_t *share[MAX_SHARES];    /* exact-size copy of each share */
    uint8_t secret[32];
    uint32_t secret_len;
    char passphrase[9];
} fixture;

static void free_fixture(fixture *f) {
    for(uint32_t i = 0; i < f->total; ++i) free(f->share[i]);
}

/* Generates a random valid share set. Returns 0 when the generator refuses
 * the random parameters, which is not a failure. */
static int build_fixture(fixture *f) {
    group_descriptor groups[3];
    uint8_t groups_length = (uint8_t)(1 + rnd(3));
    uint8_t group_threshold = (uint8_t)(1 + rnd(groups_length));
    for(uint8_t g = 0; g < groups_length; ++g) {
        uint8_t count = (uint8_t)(1 + rnd(4));
        groups[g].count = count;
        groups[g].threshold = (uint8_t)(1 + rnd(count));
        groups[g].passwords = NULL;
    }
    f->secret_len = rnd(2) ? 16 : 32;
    for(uint32_t i = 0; i < f->secret_len; ++i) f->secret[i] = (uint8_t)rnd(256);
    for(uint32_t i = 0; i < 8; ++i) f->passphrase[i] = (char)('a' + rnd(26));
    f->passphrase[8] = '\0';

    uint32_t mlen = 0;
    uint16_t *mn = malloc(GENERATE_BUFFER * sizeof(uint16_t));
    int total = slip39_generate(group_threshold, groups, groups_length, f->secret, f->secret_len,
                                f->passphrase, 0, &mlen, mn, GENERATE_BUFFER, NULL, rand_fill);
    if(total <= 0 || total > MAX_SHARES) {
        free(mn);
        return 0;
    }
    f->words = mlen;
    f->total = (uint32_t)total;
    for(uint32_t i = 0; i < f->total; ++i) {
        f->share[i] = malloc(mlen * sizeof(uint16_t));
        memcpy(f->share[i], mn + i * mlen, mlen * sizeof(uint16_t));
    }
    free(mn);
    return 1;
}

static const char *passwords_pool[] = { "a", "pw", "a longer password" };

/* Combines random subsets of a generated share set, with duplicates, shorter
 * and longer words, changed words, wrong passphrases, passwords and short
 * buffers. Any success for untouched shares must give the original secret. */
static void fuzz_combine(fixture *f, uint32_t calls) {
    for(uint32_t c = 0; c < calls; ++c) {
        int clean = 1;
        uint32_t L = f->words;
        if(rnd(6) == 0) {
            L = rnd(MAX_WORDS + 1);
            clean = 0;
        }
        int full = rnd(4) == 0;
        uint32_t n = full ? f->total : 1 + rnd(f->total + 1);
        uint32_t idx[MAX_SHARES + 1];
        for(uint32_t k = 0; k < n; ++k) idx[k] = full ? k : rnd(f->total);

        const uint16_t **ptrs = malloc(n * sizeof(*ptrs));
        const char **passwords = NULL;
        if(rnd(8) == 0) {
            passwords = calloc(n, sizeof(*passwords));
            for(uint32_t k = 0; k < n; ++k) {
                if(rnd(2)) {
                    passwords[k] = passwords_pool[rnd(3)];
                    clean = 0;
                }
            }
        }

        for(uint32_t k = 0; k < n; ++k) {
            uint16_t *w = malloc((L ? L : 1) * sizeof(uint16_t));
            uint32_t copy = L < f->words ? L : f->words;
            memcpy(w, f->share[idx[k]], copy * sizeof(uint16_t));
            for(uint32_t j = copy; j < L; ++j) w[j] = rnd_word();
            if(L != f->words) clean = 0;
            int mutated = 0;
            if(L > 0 && rnd(4) == 0) {
                clean = 0;
                mutated = 1;
                for(uint32_t m = 1 + rnd(3); m; --m) {
                    uint32_t pos = rnd(L);
                    w[pos] = rnd(2) ? rnd_word() : (uint16_t)(w[pos] ^ (1u << rnd(10)));
                }
            }
            /* Iteration exponent 0 keeps the key derivation cheap: a mutated
             * exponent of 15 would make PBKDF2 run 32768 times longer. */
            if(L >= 2) w[1] &= ~15u;
            if(L >= 3 && (L != f->words || (mutated && rnd(2)))) {
                rs1024_create_checksum(w, L, (uint8_t)((w[1] >> 4) & 1));
            }
            ptrs[k] = w;
        }

        const char *passphrase = f->passphrase;
        if(rnd(6) == 0) {
            passphrase = rnd(2) ? "" : "wrong";
            clean = 0;
        }
        uint32_t outlen = rnd(5) == 0 ? rnd(33) : f->secret_len;
        uint8_t *out = malloc(outlen ? outlen : 1);
        memset(out, 0xA5, outlen);

        int32_t rv = slip39_combine(ptrs, L, n, passphrase, passwords, out, outlen);

        CHECK(rv <= (int32_t)outlen, "combine returned %d with a %u byte buffer", rv, outlen);
        if(rv < 0) {
            /* ERROR_* codes are -1 to -17; SHAMIR_ERROR_* codes are -101 to -107. */
            CHECK((rv >= -17 && rv <= -1) || (rv >= -107 && rv <= -101), "combine returned unexpected code %d", rv);
        }
        if(clean) {
            if(outlen < f->secret_len) {
                CHECK(rv < 0, "combine into a %u byte buffer returned %d for a %u byte secret",
                      outlen, rv, f->secret_len);
            } else if(rv >= 0) {
                CHECK(rv == (int32_t)f->secret_len && memcmp(out, f->secret, f->secret_len) == 0,
                      "untouched shares recovered a wrong secret (length %d)", rv);
            } else if(full) {
                CHECK(0, "the complete untouched share set failed with %d", rv);
            }
        }

        for(uint32_t k = 0; k < n; ++k) free((void *)ptrs[k]);
        free(ptrs);
        free(passwords);
        free(out);
    }
}

int main(int argc, char **argv) {
    uint32_t iterations = argc > 1 ? (uint32_t)strtoul(argv[1], NULL, 10) : 300;
    if(iterations == 0) iterations = 1;
    const char *seed = getenv("SLIP39_FUZZ_SEED");
    rng_state = (seed ? (uint64_t)strtoull(seed, NULL, 10) : 0x5eed5eedull) | 1;

    regression_long_tokens();
    check_string_for_word_range();
    fuzz_word_lookup(iterations);
    fuzz_parser(iterations * 4);
    fuzz_strings_for_words(iterations);
    fuzz_packing(iterations);
    fuzz_decode(iterations * 4);
    for(uint32_t f = 0; f < iterations / 8 + 1; ++f) {
        fixture fx;
        if(build_fixture(&fx)) {
            fuzz_combine(&fx, 16);
            free_fixture(&fx);
        }
    }

    if(failures) {
        fprintf(stderr, "%d fuzz check(s) failed\n", failures);
        return 1;
    }
    printf("slip39 fuzz tests passed (%u iterations)\n", iterations);
    return 0;
}
