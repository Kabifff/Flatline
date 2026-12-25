cmake_minimum_required(VERSION 3.22)
project(flatline CXX)
set(CMAKE_CXX_STANDARD 17)
# Always optimised, even in debug builds: an -O0 benchmark measures nothing useful.
add_library(flatline SHARED jni.cpp kernels.cpp vkbench.cpp)
target_compile_options(flatline PRIVATE -O3 -Wall -Wextra -Wno-missing-field-initializers)
target_link_libraries(flatline PRIVATE vulkan)
