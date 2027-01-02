import { memo, type CSSProperties } from 'react';
import { interludeDotLevels, type LyricsInterlude } from '../../composables/lyricsInterlude';

export interface LyricsInterludeDotsProps {
  interlude: LyricsInterlude;
  playing: boolean;
  lowPower?: boolean;
}

const LyricsInterludeDots = memo(function LyricsInterludeDots({
  interlude,
  playing,
  lowPower = false,
}: LyricsInterludeDotsProps) {
  const levels = interludeDotLevels(interlude.progress);
  const leaving = interlude.progress > 0.92;
  return (
    <span
      className="lyrics-interlude"
      data-kind={interlude.kind}
      data-playing={playing && !lowPower ? 'true' : 'false'}
      data-leaving={leaving ? 'true' : undefined}
      aria-label={interlude.kind === 'intro' ? '前奏' : '间奏'}
      role="status"
    >
      {levels.map((level, idx) => (
        <i
          key={idx}
          className="lyrics-interlude-dot"
          style={{ '--dot-level': level.toFixed(2) } as CSSProperties}
          aria-hidden="true"
        />
      ))}
    </span>
  );
});

export default LyricsInterludeDots;
