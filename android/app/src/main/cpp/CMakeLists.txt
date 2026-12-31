cmake_minimum_required(VERSION 3.22.1)
project(ndqnn)

# The Qualcomm QNN headers are not kept in this repository. The Gradle task fetchQnn brings
# them from the vendor's public SDK archive into the build directory and passes the path here.
if(NOT QNN_INCLUDE OR NOT EXISTS "${QNN_INCLUDE}/QNN/QnnInterface.h")
  message(FATAL_ERROR "QNN headers not found at '${QNN_INCLUDE}': run the fetchQnn Gradle task")
endif()

add_library(ndqnn SHARED ndqnn.cpp)

# Both roots are needed: ndqnn.cpp includes "QNN/QnnBackend.h", while the SDK's own
# sub-headers include their siblings unqualified ("QnnCommon.h" from HTP/QnnHtpDevice.h).
target_include_directories(ndqnn PRIVATE ${QNN_INCLUDE} ${QNN_INCLUDE}/QNN)

# The QNN backend is dlopen'd at runtime from the app's nativeLibraryDir rather than linked,
# so no QNN library is needed at build time.
target_link_libraries(ndqnn android log dl)

target_compile_options(ndqnn PRIVATE -O2 -fvisibility=hidden -Wall)
