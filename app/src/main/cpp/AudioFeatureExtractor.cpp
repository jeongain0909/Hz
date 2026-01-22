// cpp/AudioFeatureExtractor.cpp
#include <jni.h>
#include <android/log.h>
#include <vector>
#include <cmath>
#include <algorithm>
#include "kiss_fft.h"

#define LOG_TAG "AudioFeatureExtractor"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

// JNI 매크로 명시적 재정의 (일반적으로 불필요)
#ifndef JNIEXPORT
#define JNIEXPORT __attribute__ ((visibility ("default")))
#endif

#ifndef JNICALL
#define JNICALL
#endif

// ==== 파라미터 정의 (YAMNet과 유사) ====
const int SAMPLE_RATE = 16000;
const int FRAME_LEN = 400;      // 25ms (16000 * 0.025)
const int FRAME_STEP = 160;     // 10ms (16000 * 0.01)
const int N_FFT = 512;
const int N_MELS = 64;
const int N_FRAMES = 96;        // 1초 오디오 → 96 프레임
const int TARGET_EMBEDDING_SIZE = 1024; // 최종 임베딩 차원

// ==== 유틸리티 함수 ====
float hzToMel(float hz) {
    return 2595.0f * log10f(1.0f + hz / 700.0f);
}

float melToHz(float mel) {
    return 700.0f * (powf(10.0f, mel / 2595.0f) - 1.0f);
}

// ==== Mel 필터 뱅크 생성 ====
std::vector<std::vector<float>> createMelFilterbank() {
    float minMel = hzToMel(20.0f);   // 20Hz
    float maxMel = hzToMel(8000.0f); // 8kHz (Nyquist의 절반)

    std::vector<float> melPoints(N_MELS + 2);
    for (int i = 0; i < N_MELS + 2; ++i) {
        melPoints[i] = minMel + (maxMel - minMel) * i / (N_MELS + 1);
    }

    std::vector<float> hzPoints(N_MELS + 2);
    for (int i = 0; i < N_MELS + 2; ++i) {
        hzPoints[i] = melToHz(melPoints[i]);
    }

    std::vector<int> fftBinIndices(N_MELS + 2);
    for (int i = 0; i < N_MELS + 2; ++i) {
        fftBinIndices[i] = static_cast<int>(hzPoints[i] * N_FFT / SAMPLE_RATE);
    }

    std::vector<std::vector<float>> filters(N_MELS, std::vector<float>(N_FFT / 2 + 1, 0.0f));

    for (int m = 0; m < N_MELS; ++m) {
        for (int k = fftBinIndices[m]; k <= fftBinIndices[m + 1]; ++k) {
            filters[m][k] = (k - fftBinIndices[m]) / float(fftBinIndices[m + 1] - fftBinIndices[m]);
        }
        for (int k = fftBinIndices[m + 1]; k <= fftBinIndices[m + 2]; ++k) {
            filters[m][k] = (fftBinIndices[m + 2] - k) / float(fftBinIndices[m + 2] - fftBinIndices[m + 1]);
        }
    }

    return filters;
}

// ==== STFT + Log-Mel 계산 ====
std::vector<std::vector<float>> computeLogMelSpectrogram(const std::vector<float>& samples) {
    static kiss_fft_cfg fftCfg = kiss_fft_alloc(N_FFT, 0, nullptr, nullptr);
    static auto melFilters = createMelFilterbank();

    std::vector<kiss_fft_cpx> fftIn(N_FFT);
    std::vector<kiss_fft_cpx> fftOut(N_FFT);

    int numFrames = (samples.size() - FRAME_LEN) / FRAME_STEP + 1;
    std::vector<std::vector<float>> logMel(numFrames, std::vector<float>(N_MELS, 0.0f));

    for (int i = 0; i < numFrames; ++i) {
        int start = i * FRAME_STEP;

        // 1. Hann Window 적용
        for (int j = 0; j < N_FFT; ++j) {
            if (start + j < samples.size() && j < FRAME_LEN) {
                float window = 0.5f * (1.0f - cosf(2.0f * M_PI * j / (FRAME_LEN - 1)));
                fftIn[j].r = samples[start + j] * window;
            } else {
                fftIn[j].r = 0.0f;
            }
            fftIn[j].i = 0.0f;
        }

        // 2. FFT 실행
        kiss_fft(fftCfg, fftIn.data(), fftOut.data());

        // 3. Magnitude 스펙트럼 계산
        std::vector<float> magnitudes(N_FFT / 2 + 1);
        for (int k = 0; k <= N_FFT / 2; ++k) {
            float real = fftOut[k].r;
            float imag = fftOut[k].i;
            magnitudes[k] = sqrtf(real * real + imag * imag);
        }

        // 4. Mel 필터 적용 + 로그 변환
        for (int m = 0; m < N_MELS; ++m) {
            float melEnergy = 0.0f;
            for (int k = 0; k <= N_FFT / 2; ++k) {
                melEnergy += magnitudes[k] * melFilters[m][k];
            }
            logMel[i][m] = logf(melEnergy + 1e-6f); // log(1e-6)으로 클리핑
        }
    }

    return logMel;
}

// ==== Min-Max 정규화 [-1, +1] ====
void normalizeLogMel(std::vector<std::vector<float>>& logMel) {
    float globalMin = 1000.0f;
    float globalMax = -1000.0f;

    // 전체 최소/최대값 찾기
    for (const auto& frame : logMel) {
        for (float val : frame) {
            globalMin = std::min(globalMin, val);
            globalMax = std::max(globalMax, val);
        }
    }

    // Min-Max 정규화: [-1, +1]
    float range = globalMax - globalMin;
    if (range < 1e-6f) range = 1.0f; // 방지

    for (auto& frame : logMel) {
        for (float& val : frame) {
            val = 2.0f * (val - globalMin) / range - 1.0f;
        }
    }
}

// ==== 평균 풀링 → 10x1024 임베딩 ====
void logMelToEmbedding(const std::vector<std::vector<float>>& logMel, float* embedding) {
    int totalFrames = logMel.size();
    int chunkSize = totalFrames / 10; // 10개 청크로 분할

    for (int i = 0; i < 10; ++i) {
        int start = i * chunkSize;
        int end = (i == 9) ? totalFrames : (i + 1) * chunkSize;

        // 각 Mel bin에 대해 평균 계산
        for (int m = 0; m < N_MELS; ++m) {
            float sum = 0.0f;
            int count = 0;
            for (int f = start; f < end; ++f) {
                if (f < logMel.size()) {
                    sum += logMel[f][m];
                    count++;
                }
            }
            float avg = count > 0 ? sum / count : 0.0f;
            embedding[i * TARGET_EMBEDDING_SIZE + m] = avg;
        }

        // 나머지 차원은 0으로 채움 (1024 - 64 = 960)
        for (int j = N_MELS; j < TARGET_EMBEDDING_SIZE; ++j) {
            embedding[i * TARGET_EMBEDDING_SIZE + j] = 0.0f;
        }
    }
}

// ==== JNI 엔트리포인트 ====
extern "C"
JNIEXPORT jfloatArray JNICALL
Java_com_example_rush_1hz_1plus_audio_FeatureExtractor_extractEmbeddings(
        JNIEnv *env, jclass clazz, jshortArray buffer) {

    // 1. PCM 버퍼 가져오기
    jshort *pcm = env->GetShortArrayElements(buffer, nullptr);
    jsize len = env->GetArrayLength(buffer); // 16000

    // 2. short → float 변환 (-1.0 ~ 1.0)
    std::vector<float> samples(len);
    for (int i = 0; i < len; ++i) {
        samples[i] = pcm[i] / 32768.0f;
    }

    env->ReleaseShortArrayElements(buffer, pcm, JNI_ABORT);

    // 3. Log-Mel 스펙트로그램 계산
    auto logMel = computeLogMelSpectrogram(samples);

    // 4. Min-Max 정규화 [-1, +1]
    normalizeLogMel(logMel);

    // 5. 10x1024 임베딩 생성
    jfloatArray result = env->NewFloatArray(10240);
    jfloat *embedding = env->GetFloatArrayElements(result, nullptr);

    logMelToEmbedding(logMel, embedding);

    env->ReleaseFloatArrayElements(result, embedding, 0);

    return result;
}

// 테스트용 함수 — float 입력을 받아, 내부에서 short로 변환 후 실제 함수 호출
extern "C"
JNIEXPORT jfloatArray JNICALL
Java_com_example_rush_1hz_1plus_cpp_AudioFeatureExtractorTest_extractEmbeddings(
        JNIEnv *env, jobject thiz, jfloatArray audio_data, jint sample_rate, jint num_samples) {

    // 1. float 배열을 short 배열로 변환 (-1.0 ~ 1.0 → -32768 ~ 32767)
    jsize len = env->GetArrayLength(audio_data);
    jfloat* floatBuffer = env->GetFloatArrayElements(audio_data, nullptr);

    jshortArray shortBuffer = env->NewShortArray(len);
    jshort* shortPtr = env->GetShortArrayElements(shortBuffer, nullptr);

    for (int i = 0; i < len; ++i) {
        float sample = floatBuffer[i];
        // 클리핑
        if (sample > 1.0f) sample = 1.0f;
        if (sample < -1.0f) sample = -1.0f;
        shortPtr[i] = static_cast<jshort>(sample * 32767.0f);
    }

    env->ReleaseFloatArrayElements(audio_data, floatBuffer, JNI_ABORT);
    env->ReleaseShortArrayElements(shortBuffer, shortPtr, 0);

    // 2. 실제 구현 함수 호출  — jclass clazz 대신 nullptr 전달 (정적 함수이므로 thiz 불필요)
    return Java_com_example_rush_1hz_1plus_audio_FeatureExtractor_extractEmbeddings(env, nullptr, shortBuffer);
}