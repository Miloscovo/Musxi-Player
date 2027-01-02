export type LyricFontWeight = 'regular' | 'medium' | 'bold';

export interface LyricsDisplay {
  alignment: 'left' | 'center';
  fontSize: number;
  colorMode: 'theme' | 'cover';
  blurInactive: boolean;
  lyricWeight: LyricFontWeight;
  translationWeight: LyricFontWeight;
}

export const lyricsDisplayKey = 'musxi-lyrics-display';

export const LYRIC_WEIGHT_OPTIONS: ReadonlyArray<{ id: LyricFontWeight; label: string; value: number }> = [
  { id: 'regular', label: '常规', value: 400 },
  { id: 'medium', label: '中等', value: 500 },
  { id: 'bold', label: '粗体', value: 700 },
];

export function lyricFontWeightValue(weight: LyricFontWeight): number {
  return weight === 'regular' ? 400 : weight === 'medium' ? 500 : 700;
}

function parseWeight(value: unknown, fallback: LyricFontWeight): LyricFontWeight {
  return value === 'regular' || value === 'medium' || value === 'bold' ? value : fallback;
}

export function readLyricsDisplay(storage: Pick<Storage, 'getItem'>): LyricsDisplay {
  try {
    const data = JSON.parse(storage.getItem(lyricsDisplayKey) || '{}');
    return {
      alignment: data?.alignment === 'left' ? 'left' : 'center',
      fontSize: Number.isInteger(data?.fontSize) && data.fontSize >= 16 && data.fontSize <= 32 ? data.fontSize : 20,
      colorMode: data?.colorMode === 'cover' ? 'cover' : 'theme',
      blurInactive: data?.blurInactive === true,
      lyricWeight: parseWeight(data?.lyricWeight, 'bold'),
      translationWeight: parseWeight(data?.translationWeight, 'medium'),
    };
  } catch {
    return {
      alignment: 'center',
      fontSize: 20,
      colorMode: 'theme',
      blurInactive: false,
      lyricWeight: 'bold',
      translationWeight: 'medium',
    };
  }
}
