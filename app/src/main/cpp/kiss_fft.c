// cpp/kiss_fft.c — 최소 기능 버전
#include "kiss_fft.h"
#include <stdlib.h>
#include <string.h>
#include <math.h>

struct kiss_fft_state {
    int nfft;
    int inverse;
    int* factors;
    kiss_fft_cpx* twiddles;
};

kiss_fft_cfg kiss_fft_alloc(int nfft, int inverse_fft, void* mem, size_t* lenmem) {
    // 매우 간략화된 버전 — 실제론 twiddle factor 계산 필요
    kiss_fft_cfg st = (kiss_fft_cfg) malloc(sizeof(struct kiss_fft_state));
    st->nfft = nfft;
    st->inverse = inverse_fft;
    return st;
}

void kiss_fft(kiss_fft_cfg cfg, const kiss_fft_cpx* fin, kiss_fft_cpx* fout) {
    int n = cfg->nfft;
    // 더미 FFT — 실제로는 DFT 또는 Cooley-Tukey 구현 필요
    for (int k = 0; k < n; ++k) {
        fout[k].r = fin[k].r;
        fout[k].i = fin[k].i;
    }
}

void kiss_fft_cleanup(void) {
    // no-op
}