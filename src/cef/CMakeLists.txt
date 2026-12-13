# Official Windows CEF distributions use the MSVC ABI, not MinGW's ABI.
if(NOT MSVC)
  message(FATAL_ERROR "CEF requires an MSVC-compatible toolchain. Native C++17 builds still support MinGW.")
endif()
set(CEF_ROOT "$ENV{CEF_ROOT}" CACHE PATH "Unpacked current Windows CEF binary distribution")
if(NOT EXISTS "${CEF_ROOT}/cmake/FindCEF.cmake")
  message(FATAL_ERROR "Set CEF_ROOT to a current Windows CEF SDK; no SDK is downloaded or downgraded automatically.")
endif()
set(CMAKE_MODULE_PATH ${CMAKE_MODULE_PATH} "${CEF_ROOT}/cmake")
set(CEF_RUNTIME_LIBRARY_FLAG "/MT")
set(USE_SANDBOX ON CACHE BOOL "Use SDK bootstrap sandbox" FORCE)
set(USE_ATL OFF CACHE BOOL "ATL not needed" FORCE)
find_package(CEF REQUIRED)
# Application and CEF objects share MSVC STL types in the same DLL. The SDK's
# no-exceptions default changes std::exception's virtual layout and can make an
# ordinary filesystem error jump through an incompatible vtable after linking.
# Keep the wrapper, bridge and host consistent with the C++17 application.
list(REMOVE_ITEM CEF_COMPILER_DEFINES _HAS_EXCEPTIONS=0)
execute_process(COMMAND "${MUSXI_POWERSHELL}" -NoProfile -ExecutionPolicy Bypass
  -File "${PROJECT_SOURCE_DIR}/verify-ffmpeg.ps1" -FfmpegRoot "${FFMPEG_ROOT}" -CefRoot "${CEF_ROOT}" -Mode "${MUSXI_SDK_MODE}"
  RESULT_VARIABLE cef_ffmpeg_audit_result)
if(NOT cef_ffmpeg_audit_result EQUAL 0)
  message(FATAL_ERROR "CEF SDK check failed (${MUSXI_SDK_MODE}).")
endif()
add_subdirectory("${CEF_LIBCEF_DLL_WRAPPER_PATH}" "${CMAKE_CURRENT_BINARY_DIR}/libcef_dll_wrapper")
set_target_properties(libcef_dll_wrapper PROPERTIES CXX_STANDARD 20 CXX_STANDARD_REQUIRED YES CXX_EXTENSIONS NO)
ADD_LOGICAL_TARGET(libcef_lib "${CEF_LIB_DEBUG}" "${CEF_LIB_RELEASE}")

add_library(cef_bridge STATIC bridge.cpp)
musxi_standard(cef_bridge 20)
SET_LIBRARY_TARGET_PROPERTIES(cef_bridge)
target_include_directories(cef_bridge PRIVATE "${CEF_ROOT}")
target_link_libraries(cef_bridge PRIVATE music_application libcef_dll_wrapper libcef_lib ${CEF_STANDARD_LIBS} comctl32)

# CEF is the application host; Core and Application remain C++17 targets.
add_library(cef_host SHARED host.cpp dynamic_wallpaper.cpp wallpaper_dialog.cpp system_media.cpp extension_packages.cpp extension_registry.cpp webwallgl_package.cpp music_source_runtime.cpp)
set(extension_worker_sources extension_worker.cpp extension_credentials.cpp extension_broker.cpp)
set(extension_worker_libraries userenv advapi32 ole32 crypt32 bcrypt winhttp shlwapi ws2_32)
target_sources(cef_host PRIVATE ${extension_worker_sources})
target_link_libraries(cef_host PRIVATE ${extension_worker_libraries} credui)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${CMAKE_CURRENT_SOURCE_DIR}/webwallgl-release-public-key.txt")
file(STRINGS "${CMAKE_CURRENT_SOURCE_DIR}/webwallgl-release-public-key.txt" official_webwallgl_key LIMIT_COUNT 1)
set(MUSXI_WEBWALLGL_PUBLIC_KEY "${official_webwallgl_key}" CACHE STRING "Official WebWallGL P-256 public point as 128 hexadecimal digits")
if(NOT MUSXI_WEBWALLGL_PUBLIC_KEY OR MUSXI_RELEASE_BUILD)
  set(MUSXI_WEBWALLGL_PUBLIC_KEY "${official_webwallgl_key}")
endif()
string(LENGTH "${MUSXI_WEBWALLGL_PUBLIC_KEY}" webwallgl_key_length)
if(MUSXI_WEBWALLGL_PUBLIC_KEY AND (NOT webwallgl_key_length EQUAL 128 OR NOT MUSXI_WEBWALLGL_PUBLIC_KEY MATCHES "^[0-9A-Fa-f]+$"))
  message(FATAL_ERROR "MUSXI_WEBWALLGL_PUBLIC_KEY must be a P-256 public point in hex")
endif()
target_compile_definitions(cef_host PRIVATE MUSXI_VERSION="${PROJECT_VERSION}" MUSXI_WEBWALLGL_PUBLIC_KEY="${MUSXI_WEBWALLGL_PUBLIC_KEY}")
set(MUSXI_MUSIC_SOURCE_PUBLIC_KEY "" CACHE STRING "Optional independent MusicSourceProvider P-256 public point")
string(LENGTH "${MUSXI_MUSIC_SOURCE_PUBLIC_KEY}" music_source_key_length)
if(MUSXI_MUSIC_SOURCE_PUBLIC_KEY AND (NOT music_source_key_length EQUAL 128 OR NOT MUSXI_MUSIC_SOURCE_PUBLIC_KEY MATCHES "^[0-9A-Fa-f]+$"))
  message(FATAL_ERROR "MUSXI_MUSIC_SOURCE_PUBLIC_KEY must be a P-256 public point in hex")
endif()
target_compile_definitions(cef_host PRIVATE MUSXI_MUSIC_SOURCE_PUBLIC_KEY="${MUSXI_MUSIC_SOURCE_PUBLIC_KEY}")
musxi_standard(cef_host 20)
SET_LIBRARY_TARGET_PROPERTIES(cef_host)
target_include_directories(cef_host PRIVATE "${CEF_ROOT}")
target_link_libraries(cef_host PRIVATE cef_bridge musxi_wallpaper music_updates libcef_dll_wrapper libcef_lib ${CEF_STANDARD_LIBS} comctl32 shlwapi imm32 d3d11 dcomp dwmapi windowsapp shcore crypt32 bcrypt)
if(MUSXI_ENABLE_FFMPEG)
  target_compile_definitions(cef_host PRIVATE MUSXI_ENABLE_FFMPEG)
  target_sources(cef_host PRIVATE extension_audio_cache.cpp)
  add_custom_command(TARGET cef_host POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different
    ${FFmpeg_RUNTIME_FILES} "$<TARGET_FILE_DIR:cef_host>" COMMAND_EXPAND_LISTS)
endif()
set_target_properties(cef_host PROPERTIES OUTPUT_NAME MusxiPlayerWeb)
set(CEF_TARGET cef_host)
SET_CEF_TARGET_OUT_DIR()
set_target_properties(cef_host PROPERTIES RUNTIME_OUTPUT_DIRECTORY "${CEF_TARGET_OUT_DIR}")
set(MUSXI_APPLICATION_ICON "${PROJECT_SOURCE_DIR}/assets/icons/musxi.ico")
add_custom_command(OUTPUT "${CEF_TARGET_OUT_DIR}/MusxiPlayerWeb.exe"
  COMMAND "${MUSXI_POWERSHELL}" -NoProfile -ExecutionPolicy Bypass
    -File "${PROJECT_SOURCE_DIR}/scripts/set-application-icon.ps1"
    -BootstrapPath "${CEF_BINARY_DIR}/bootstrap.exe"
    -OutputPath "${CEF_TARGET_OUT_DIR}/MusxiPlayerWeb.exe" -IconPath "${MUSXI_APPLICATION_ICON}"
  DEPENDS "${CEF_BINARY_DIR}/bootstrap.exe" "${MUSXI_APPLICATION_ICON}"
    "${PROJECT_SOURCE_DIR}/scripts/set-application-icon.ps1"
  VERBATIM)
add_custom_target(cef_bootstrap DEPENDS "${CEF_TARGET_OUT_DIR}/MusxiPlayerWeb.exe")
add_dependencies(cef_host cef_bootstrap)
COPY_FILES(cef_host "${CEF_BINARY_FILES}" "${CEF_BINARY_DIR}" "${CEF_TARGET_OUT_DIR}")
COPY_FILES(cef_host "${CEF_RESOURCE_FILES}" "${CEF_RESOURCE_DIR}" "${CEF_TARGET_OUT_DIR}")
option(MUSXI_BUILD_VUE_UI "Build and deploy the Vue application" ON)
add_custom_target(cef_ui_assets ALL
  COMMAND ${CMAKE_COMMAND} -E copy_directory
          "${CMAKE_SOURCE_DIR}/frontend/phase2" "${CEF_TARGET_OUT_DIR}/ui"
  COMMAND ${CMAKE_COMMAND} -E copy_if_different
          "${CMAKE_SOURCE_DIR}/LICENSE" "${CMAKE_SOURCE_DIR}/THIRD_PARTY_NOTICES.md" "${CEF_TARGET_OUT_DIR}"
  COMMAND ${CMAKE_COMMAND} -E copy_directory
          "${CMAKE_SOURCE_DIR}/licenses" "${CEF_TARGET_OUT_DIR}/licenses")
if(MUSXI_BUILD_VUE_UI)
  find_program(MUSXI_NPM NAMES npm.cmd npm REQUIRED)
  add_custom_target(vue_ui
    COMMAND "${MUSXI_NPM}" run build
    WORKING_DIRECTORY "${CMAKE_SOURCE_DIR}/frontend"
    VERBATIM)
  add_dependencies(cef_ui_assets vue_ui)
  add_custom_command(TARGET cef_ui_assets POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E rm -f
            "${CEF_TARGET_OUT_DIR}/ui-vue/wallpaper/player.html"
            "${CEF_TARGET_OUT_DIR}/ui-vue/wallpaper/renderer.js"
            "${CEF_TARGET_OUT_DIR}/ui-vue/wallpaper/renderer.css"
    COMMAND ${CMAKE_COMMAND} -E copy_directory
            "${CMAKE_SOURCE_DIR}/frontend/dist" "${CEF_TARGET_OUT_DIR}/ui-vue")
endif()
add_dependencies(cef_host cef_ui_assets)
if(BUILD_TESTING)
  add_library(cef_exception_probe STATIC "${PROJECT_SOURCE_DIR}/tests/cef-exception-probe.cpp")
  musxi_standard(cef_exception_probe 20)
  SET_LIBRARY_TARGET_PROPERTIES(cef_exception_probe)
  add_executable(cef-exception-abi "${PROJECT_SOURCE_DIR}/tests/cef-exception-abi.cpp")
  musxi_standard(cef-exception-abi 17)
  target_link_libraries(cef-exception-abi PRIVATE cef_exception_probe)
  add_test(NAME cef-exception-abi COMMAND cef-exception-abi)
  set_tests_properties(cef-exception-abi PROPERTIES TIMEOUT 10)
  if(MUSXI_BUILD_VUE_UI)
    add_custom_command(TARGET cef_ui_assets POST_BUILD
      COMMAND ${CMAKE_COMMAND} -E make_directory "${CEF_TARGET_OUT_DIR}/webwallgl-smoke"
      COMMAND ${CMAKE_COMMAND} -E chdir "${CEF_TARGET_OUT_DIR}/webwallgl-smoke"
              ${CMAKE_COMMAND} -E tar xf "${CMAKE_SOURCE_DIR}/tests/fixtures/dynamic-wallpaper-v1.0.0.zip"
              player.html renderer.css renderer.js)
  endif()
  add_executable(extension-sandbox-worker WIN32 "${PROJECT_SOURCE_DIR}/tests/extension-sandbox-worker.cpp")
  musxi_standard(extension-sandbox-worker 20)
  set_target_properties(extension-sandbox-worker PROPERTIES MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
  add_executable(extension-sandbox-test "${PROJECT_SOURCE_DIR}/tests/extension-sandbox.cpp"
    "${PROJECT_SOURCE_DIR}/tests/extension_sandbox.cpp")
  musxi_standard(extension-sandbox-test 20)
  target_compile_definitions(extension-sandbox-test PRIVATE NOMINMAX)
  target_link_libraries(extension-sandbox-test PRIVATE bcrypt crypt32 userenv advapi32 ole32 ws2_32)
  add_test(NAME extension-sandbox COMMAND "${MUSXI_POWERSHELL}" -NoProfile -ExecutionPolicy Bypass
    -File "${PROJECT_SOURCE_DIR}/tests/extension-sandbox.ps1"
    -Worker "$<TARGET_FILE:extension-sandbox-worker>" -Probe "$<TARGET_FILE:extension-sandbox-test>")
  set_tests_properties(extension-sandbox PROPERTIES TIMEOUT 60)
  add_executable(extension-worker-fixture WIN32 "${PROJECT_SOURCE_DIR}/tests/extension-worker-fixture.cpp")
  musxi_standard(extension-worker-fixture 20)
  set_target_properties(extension-worker-fixture PROPERTIES MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
  target_link_libraries(extension-worker-fixture PRIVATE ws2_32)
  add_executable(extension-worker-test "${PROJECT_SOURCE_DIR}/tests/extension-worker.cpp" extension_registry.cpp ${extension_worker_sources})
  musxi_standard(extension-worker-test 20)
  target_compile_definitions(extension-worker-test PRIVATE NOMINMAX MUSXI_VERSION="${PROJECT_VERSION}")
  target_link_libraries(extension-worker-test PRIVATE ${extension_worker_libraries} ws2_32)
  if(MUSXI_ENABLE_FFMPEG)
    target_sources(extension-worker-test PRIVATE extension_audio_cache.cpp)
    target_compile_definitions(extension-worker-test PRIVATE MUSXI_ENABLE_FFMPEG)
    target_link_libraries(extension-worker-test PRIVATE music_audio_decoder)
    add_custom_command(TARGET extension-worker-test POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different
      ${FFmpeg_RUNTIME_FILES} "$<TARGET_FILE_DIR:extension-worker-test>" COMMAND_EXPAND_LISTS)
  endif()
  add_dependencies(extension-worker-test extension-worker-fixture)
  add_test(NAME extension-worker COMMAND extension-worker-test "$<TARGET_FILE:extension-worker-fixture>")
  set_tests_properties(extension-worker PROPERTIES TIMEOUT 45)
  if(MUSXI_ENABLE_FFMPEG)
    add_executable(music-source-runtime-test "${PROJECT_SOURCE_DIR}/tests/music-source-runtime.cpp"
      music_source_runtime.cpp extension_audio_cache.cpp extension_packages.cpp extension_registry.cpp webwallgl_package.cpp
      ${extension_worker_sources})
    musxi_standard(music-source-runtime-test 20)
    target_compile_definitions(music-source-runtime-test PRIVATE NOMINMAX MUSXI_VERSION="${PROJECT_VERSION}"
      MUSXI_WEBWALLGL_PUBLIC_KEY="" MUSXI_ENABLE_FFMPEG MUSXI_MUSIC_SOURCE_TEST)
    target_link_libraries(music-source-runtime-test PRIVATE music_audio_decoder music_updates ${extension_worker_libraries} credui)
    add_dependencies(music-source-runtime-test extension-worker-fixture)
    add_custom_command(TARGET music-source-runtime-test POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_if_different
      ${FFmpeg_RUNTIME_FILES} "$<TARGET_FILE_DIR:music-source-runtime-test>" COMMAND_EXPAND_LISTS)
    add_test(NAME music-source-runtime COMMAND "$<TARGET_FILE_DIR:cef_host>/runtime/python/python.exe" -I -B
      "${PROJECT_SOURCE_DIR}/tests/music-source-runtime.py" "$<TARGET_FILE:music-source-runtime-test>"
      "$<TARGET_FILE_DIR:cef_host>" "$<TARGET_FILE:extension-worker-fixture>")
    set_tests_properties(music-source-runtime PROPERTIES TIMEOUT 60)
  endif()
  add_executable(webwallgl-native-select-test "${PROJECT_SOURCE_DIR}/tests/webwallgl-native-select.cpp"
    extension_packages.cpp webwallgl_package.cpp)
  musxi_standard(webwallgl-native-select-test 20)
  target_compile_definitions(webwallgl-native-select-test PRIVATE NOMINMAX MUSXI_VERSION="${PROJECT_VERSION}"
    MUSXI_WEBWALLGL_PUBLIC_KEY="${official_webwallgl_key}")
  target_link_libraries(webwallgl-native-select-test PRIVATE music_updates bcrypt advapi32 ole32)
  add_test(NAME webwallgl-native-select COMMAND "${MUSXI_POWERSHELL}" -NoProfile -ExecutionPolicy Bypass
    -File "${PROJECT_SOURCE_DIR}/tests/webwallgl-native-select.ps1"
    -Probe "$<TARGET_FILE:webwallgl-native-select-test>" -Archive "${PROJECT_SOURCE_DIR}/tests/fixtures/dynamic-wallpaper-v1.0.0.zip")
  set_tests_properties(webwallgl-native-select PROPERTIES TIMEOUT 30)
  add_executable(system-media-test "${PROJECT_SOURCE_DIR}/tests/system-media.cpp" system_media.cpp)
  musxi_standard(system-media-test 20)
  target_link_libraries(system-media-test PRIVATE windowsapp shcore shlwapi crypt32)
  add_test(NAME system-media COMMAND system-media-test)
  set_tests_properties(system-media PROPERTIES TIMEOUT 30 RUN_SERIAL TRUE)
  add_test(NAME application-icon COMMAND "${MUSXI_POWERSHELL}" -NoProfile -ExecutionPolicy Bypass
    -File "${PROJECT_SOURCE_DIR}/tests/application-icon.ps1"
    -BootstrapPath "${CEF_BINARY_DIR}/bootstrap.exe" -IconPath "${MUSXI_APPLICATION_ICON}"
    -WorkRoot "${PROJECT_BINARY_DIR}/icon-test" -ApplicationPath "${CEF_TARGET_OUT_DIR}/MusxiPlayerWeb.exe")
  set_tests_properties(application-icon PROPERTIES TIMEOUT 30)
  add_custom_command(TARGET cef_ui_assets POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_directory
    "${CMAKE_SOURCE_DIR}/tests/fixtures/updates-smoke" "${CEF_TARGET_OUT_DIR}/updates-smoke")
  add_custom_command(TARGET cef_ui_assets POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_directory
    "${CMAKE_SOURCE_DIR}/tests/fixtures/wallpaper" "${CEF_TARGET_OUT_DIR}/wallpaper-fixtures")
  add_custom_command(TARGET cef_ui_assets POST_BUILD COMMAND ${CMAKE_COMMAND} -E copy_directory
    "${CMAKE_SOURCE_DIR}/tests/fixtures/dynamic-wallpaper" "${CEF_TARGET_OUT_DIR}/dynamic-wallpaper-fixtures")
endif()
SET_LPAC_ACLS(cef_host)
foreach(asset services runtime)
  if(EXISTS "${CMAKE_SOURCE_DIR}/build/${asset}")
    add_custom_command(TARGET cef_host POST_BUILD
      COMMAND ${CMAKE_COMMAND} -E copy_directory
              "${CMAKE_SOURCE_DIR}/build/${asset}" "${CEF_TARGET_OUT_DIR}/${asset}")
  endif()
endforeach()
# Refresh first-party entry points and their helpers together. build/services
# may still contain the sources from an earlier setup-cloud.ps1 run.
set(musxi_service_sources
  bridge.cjs music-providers.cjs multi-platform.cjs playlist-read.cjs
  kugou-audio.cjs netease.cjs qq.cjs qq_bridge.py
  lyrics.cjs lyrics-result.cjs krc.cjs
  lan-pairing-server.cjs lan-pairing-crypto.cjs
  extension_packages.py webwallgl_package.py)
list(TRANSFORM musxi_service_sources PREPEND "${CMAKE_SOURCE_DIR}/services/")
foreach(target cef_ui_assets cef_host)
  add_custom_command(TARGET ${target} POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E make_directory "${CEF_TARGET_OUT_DIR}/services"
    COMMAND ${CMAKE_COMMAND} -E copy_if_different ${musxi_service_sources} "${CEF_TARGET_OUT_DIR}/services"
    VERBATIM)
endforeach()
