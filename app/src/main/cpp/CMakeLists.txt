# SPDX-License-Identifier: GPL-3.0-or-later
#
# Builds LibVNCClient (the client half of LibVNCServer) from the pinned submodule, and the JNI
# bridge that the app loads as libmarionette_vnc.so. See README.md for the dependency choices.
cmake_minimum_required(VERSION 3.22.1)
project(marionette_vnc C)

set(VNC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libvncserver)
if(NOT EXISTS ${VNC_DIR}/src/libvncclient/rfbclient.c)
  message(FATAL_ERROR "LibVNCServer sources are missing. Run: git submodule update --init")
endif()

# config/rfb/rfbconfig.h is written by hand; stop the build if the submodule moves to another
# version without that file being checked again.
file(STRINGS ${VNC_DIR}/CMakeLists.txt VNC_PROJECT_LINE REGEX "^project\\(LibVNCServer VERSION")
if(NOT VNC_PROJECT_LINE MATCHES "VERSION 0\\.9\\.15 ")
  message(FATAL_ERROR "LibVNCServer is not 0.9.15; update config/rfb/rfbconfig.h. Found: ${VNC_PROJECT_LINE}")
endif()

find_package(ZLIB REQUIRED)

# rfbclient.c includes the encoding decoders (zrle.c, hextile.c, ...) itself.
add_library(vncclient STATIC
  ${VNC_DIR}/src/libvncclient/cursor.c
  ${VNC_DIR}/src/libvncclient/listen.c
  ${VNC_DIR}/src/libvncclient/rfbclient.c
  ${VNC_DIR}/src/libvncclient/sockets.c
  ${VNC_DIR}/src/libvncclient/vncviewer.c
  ${VNC_DIR}/src/libvncclient/tls_none.c
  ${VNC_DIR}/src/common/sockets.c
  ${VNC_DIR}/src/common/crypto_included.c
  ${VNC_DIR}/src/common/sha1.c
  ${VNC_DIR}/src/common/d3des.c
  ${VNC_DIR}/src/common/minilzo.c
)
target_include_directories(vncclient
  PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/config
    ${VNC_DIR}/include
  PRIVATE
    ${VNC_DIR}/src/common
    ${VNC_DIR}/src/libvncclient
)
# Upstream's warnings are upstream's; they would hide our own.
target_compile_options(vncclient PRIVATE -w -fvisibility=hidden)
target_link_libraries(vncclient PUBLIC ZLIB::ZLIB)

add_library(marionette_vnc SHARED vnc_jni.c)
# Only the JNIEXPORT functions are exported.
target_compile_options(marionette_vnc PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
target_link_libraries(marionette_vnc PRIVATE vncclient jnigraphics log)
