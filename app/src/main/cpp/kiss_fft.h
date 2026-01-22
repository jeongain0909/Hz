// cpp/kiss_fft.h
#ifndef KISS_FFT_H
#define KISS_FFT_H

#include <stdlib.h>
#include <stdio.h>
#include <math.h>
#include <string.h>

#ifdef __cplusplus
extern "C" {
#endif

/*
 * kiss_fft.h
 *
 * See kiss_fft.c for more details on the license.
 */

struct kiss_fft_state;
typedef struct kiss_fft_state* kiss_fft_cfg;

typedef struct {
    float r;
    float i;
} kiss_fft_cpx;

kiss_fft_cfg kiss_fft_alloc(int nfft, int inverse_fft, void* mem, size_t* lenmem);
void kiss_fft(kiss_fft_cfg cfg, const kiss_fft_cpx* fin, kiss_fft_cpx* fout);
void kiss_fft_cleanup(void);

#ifdef __cplusplus
}
#endif

#endif