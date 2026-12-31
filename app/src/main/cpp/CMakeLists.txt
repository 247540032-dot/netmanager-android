cmake_minimum_required(VERSION 3.22.1)
project(netmanager_ai LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# GitHub Actions derleme adiminda llama.cpp deposu bu klasore klonlanacak
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp bulunamadi: ${LLAMA_CPP_DIR}. Lutfen GitHub Actions adiminda app/src/main/cpp/llama.cpp klasorune klonlayin.")
endif()

# APK boyutunu ve derleme suresini dusuk tutmak icin gereksiz araclari kapat
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

# NetManager Kotlin <-> C++ JNI koprusu
add_library(netmanager_ai SHARED
    llama_jni.cpp
)

target_include_directories(netmanager_ai PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(netmanager_ai
    llama
    ${log-lib}
    ${android-lib}
)

# --- Ag Motorlari (libarpspoof.so ve libtraffic_monitor.so) ---
add_executable(arpspoof arp_sender.c)
set_target_properties(arpspoof PROPERTIES
    OUTPUT_NAME "arpspoof"
    PREFIX "lib"
    SUFFIX ".so"
)

add_executable(traffic_monitor traffic_monitor.c)
set_target_properties(traffic_monitor PROPERTIES
    OUTPUT_NAME "traffic_monitor"
    PREFIX "lib"
    SUFFIX ".so"
)
