file(MAKE_DIRECTORY "${OUT}")
function(run)
  execute_process(COMMAND "${FFMPEG}" -hide_banner -loglevel error -y ${ARGV}
    RESULT_VARIABLE result ERROR_VARIABLE details)
  if(NOT result EQUAL 0)
    message(FATAL_ERROR "Audio fixture generation failed: ${details}")
  endif()
endfunction()
# Distinct channel chirps make seek/ordering errors measurable, unlike silence.
run(-f lavfi -i "aevalsrc=0.3*sin(2*PI*(220*t+55*t*t))|0.2*sin(2*PI*(440*t+70*t*t)):s=44100:d=3.137"
    -c:a pcm_s16le "${OUT}/source.wav")
foreach(pair "mp3|libmp3lame" "flac|flac" "m4a|aac" "aac|aac" "ogg|libvorbis" "opus|libopus" "wma|wmav2")
  string(REPLACE "|" ";" fields "${pair}")
  list(GET fields 0 extension)
  list(GET fields 1 encoder)
  run(-i "${OUT}/source.wav" -c:a "${encoder}" "${OUT}/source.${extension}")
endforeach()
execute_process(COMMAND node "${CMAKE_CURRENT_LIST_DIR}/dsd512-fixture.cjs" "${OUT}/source.dsf"
  COMMAND_ERROR_IS_FATAL ANY)
foreach(extension wav mp3 flac m4a aac ogg opus wma dsf)
  run(-i "${OUT}/source.${extension}" -af "aresample=48000:filter_size=128:tsf=dblp:osf=flt:ochl=stereo"
      -c:a pcm_f32le -f f32le "${OUT}/${extension}.f32")
endforeach()
run(-i "${OUT}/source.wav" -af "aresample=32000:filter_size=128:tsf=dblp:osf=flt:ochl=mono:rematrix_maxval=1"
    -c:a pcm_f32le -f f32le "${OUT}/mono.f32")
run(-i "${OUT}/source.wav" -af "aresample=96000:filter_size=128:tsf=dblp:osf=flt:ochl=5.1"
    -c:a pcm_f32le -f f32le "${OUT}/surround.f32")
run(-f lavfi -i "anullsrc=r=44100:cl=stereo" -t 180 -c:a wmav2 "${OUT}/long.wma")
run(-f lavfi -i "aevalsrc=0.2*sin(2*PI*997*t)|0.15*sin(2*PI*733*t):s=48000:d=0.25" -c:a pcm_s24le "${OUT}/gapless.wav")
run(-f lavfi -i "sine=frequency=431:sample_rate=96000:duration=0.25" -c:a pcm_s24le "${OUT}/gapless-mono.wav")
foreach(pair "mp3|libmp3lame" "flac|flac" "m4a|aac" "opus|libopus")
  string(REPLACE "|" ";" fields "${pair}")
  list(GET fields 0 extension)
  list(GET fields 1 encoder)
  run(-i "${OUT}/gapless.wav" -c:a "${encoder}" "${OUT}/gapless.${extension}")
endforeach()
# Embedded lyrics: Vorbis comment, ID3v2 USLT (lyrics-eng) and MP4 ©lyr.
run(-i "${OUT}/source.wav" -t 1 -c:a flac -metadata "LYRICS=[00:00.50]Tagged line" -metadata "title=Tagged Song Live" -metadata "artist=Tagged Artist" -metadata "album=Tagged Album" "${OUT}/lyrics.flac")
run(-i "${OUT}/source.wav" -t 1 -c:a libmp3lame -id3v2_version 3 -metadata "lyrics-eng=[00:00.50]Tagged line" "${OUT}/lyrics.mp3")
run(-i "${OUT}/source.wav" -t 1 -c:a aac -metadata "lyrics=[00:00.50]Tagged line" "${OUT}/lyrics.m4a")
run(-i "${OUT}/source.wav" -t 1 -c:a flac -metadata "REPLAYGAIN_TRACK_GAIN=+6.0 dB" -metadata "REPLAYGAIN_TRACK_PEAK=0.8" "${OUT}/replaygain.flac")
run(-i "${OUT}/source.wav" -t 1 -c:a libmp3lame -metadata "REPLAYGAIN_TRACK_GAIN=-6.0 dB" "${OUT}/replaygain.mp3")
run(-i "${OUT}/source.wav" -t 1 -c:a flac -metadata "REPLAYGAIN_TRACK_GAIN=3broken" -metadata "REPLAYGAIN_TRACK_PEAK=0.2" "${OUT}/bad-replaygain.flac")
