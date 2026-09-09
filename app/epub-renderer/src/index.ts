import type { HeliumAndroidBridge, HeliumReaderBridge } from './types';

import { parseCoverForAndroid, parseCoverFromUrl } from './cover';
import {
  parseMetadata,
  parseMetadataForAndroid,
  parseMetadataFromUrl,
} from './metadata';
import {
  closeBook,
  nextPage,
  openBook,
  previousPage,
  resizeReader,
  setVolumeDirection,
  setOverview,
  setReadingStyle,
  seekPage,
  scrubPage,
} from './reader';

declare global {
  interface Window {
    HeliumAndroid?: HeliumAndroidBridge;
    HeliumReader?: HeliumReaderBridge;
    HeliumEpub: {
      parseMetadata: typeof parseMetadata;
      parseMetadataFromUrl: typeof parseMetadataFromUrl;
      parseMetadataForAndroid: typeof parseMetadataForAndroid;
      parseCoverFromUrl: typeof parseCoverFromUrl;
      parseCoverForAndroid: typeof parseCoverForAndroid;
      openBook: typeof openBook;
      nextPage: typeof nextPage;
      previousPage: typeof previousPage;
      resizeReader: typeof resizeReader;
      setVolumeDirection: typeof setVolumeDirection;
      closeBook: typeof closeBook;
      setOverview: typeof setOverview;
      setReadingStyle: typeof setReadingStyle;
      seekPage: typeof seekPage;
      scrubPage: typeof scrubPage;
    };
  }
}

window.HeliumEpub = {
  parseMetadata,
  parseMetadataFromUrl,
  parseMetadataForAndroid,
  parseCoverFromUrl,
  parseCoverForAndroid,
  openBook,
  nextPage,
  previousPage,
  resizeReader,
  setVolumeDirection,
  setOverview,
  setReadingStyle,
  seekPage,
  scrubPage,
  closeBook,
};

window.dispatchEvent(new CustomEvent('helium-epub-ready'));
window.HeliumAndroid?.onReady();
