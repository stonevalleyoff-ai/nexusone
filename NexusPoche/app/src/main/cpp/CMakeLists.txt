cmake_minimum_required(VERSION 3.22)
project(nexuspoche LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE STREQUAL "Release")
    # Un moteur compilé sans optimisation est des dizaines de fois plus lent : jamais, même dans une version d'essai.
    set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
    set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG")
    set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG")
endif()

# llama.cpp (licence MIT), version b13721, désignée par l'empreinte de son code et non par son nom.
include(FetchContent)
FetchContent_Declare(llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG 9835ebd03ce75497e8c6ab04397d1ef4a5c47ebe)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)   # accélère la lecture en mode économe
if(ANDROID)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        # Cœurs Cortex-A76/A78 et suivants. L'appli vérifie que le téléphone a ces instructions avant de charger le moteur.
        set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
    else()
        # L'émulateur Android sur PC n'imite pas ces instructions-là.
        foreach(option AVX AVX2 BMI2 FMA F16C)
            set(GGML_${option} OFF CACHE BOOL "" FORCE)
        endforeach()
    endif()
endif()
FetchContent_MakeAvailable(llama)

add_library(nexuspoche SHARED jni.cpp moteur.cpp)
target_link_libraries(nexuspoche PRIVATE llama)
if(ANDROID)
    target_link_libraries(nexuspoche PRIVATE log)
else()
    # Sur un PC : la même bibliothèque, pour les essais avec le vrai modèle (tests/ de Gradle).
    find_package(JNI REQUIRED)
    target_include_directories(nexuspoche PRIVATE ${JNI_INCLUDE_DIRS})
endif()
