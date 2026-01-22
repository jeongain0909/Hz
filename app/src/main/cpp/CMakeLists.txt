# cpp/CMakeLists.txt
cmake_minimum_required(VERSION 3.22.1)

# 프로젝트 이름
project("rush_hz_plus")

# C++17 사용
set(CMAKE_CXX_STANDARD 17)

# kiss_fft 라이브러리 추가
add_library(kiss_fft STATIC
        kiss_fft.c
)

# 메인 네이티브 라이브러리
add_library(audio_processor SHARED
        AudioFeatureExtractor.cpp
)

# 헤더 파일 경로 지정
target_include_directories(audio_processor PRIVATE .)

# Android 로깅 라이브러리 링크
find_library(log-lib log)

# 라이브러리 링크
target_link_libraries(audio_processor
        kiss_fft
        ${log-lib}
)

# 최적화 플래그 (릴리스 빌드용)
if (CMAKE_BUILD_TYPE STREQUAL "Release")
    target_compile_options(audio_processor PRIVATE -O3 -ffast-math)
endif()