import type { HeliumAndroidBridge, HeliumReaderBridge } from './bridge/types';

import { parseCoverForAndroid, parseCoverFromUrl } from './epub/cover';
import {
  parseMetadata,
  parseMetadataForAndroid,
  parseMetadataFromUrl,
} from './epub/metadata';
import {
  closeBook,
  openBook,
  resizeReader,
  setReadingStyle,
  prepareBitmapPage,
  prepareCurrentBitmapPage,
  prepareAdjacentBitmapPage,
  prepareBitmapLocation,
  prepareBitmapHref,
} from './runtime/reader';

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
      resizeReader: typeof resizeReader;
      closeBook: typeof closeBook;
      setReadingStyle: typeof setReadingStyle;
      prepareBitmapPage: typeof prepareBitmapPage;
      prepareCurrentBitmapPage: typeof prepareCurrentBitmapPage;
      prepareAdjacentBitmapPage: typeof prepareAdjacentBitmapPage;
      prepareBitmapLocation: typeof prepareBitmapLocation;
      prepareBitmapHref: typeof prepareBitmapHref;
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
  resizeReader,
  setReadingStyle,
  prepareBitmapPage,
  prepareCurrentBitmapPage,
  prepareAdjacentBitmapPage,
  prepareBitmapLocation,
  prepareBitmapHref,
  closeBook,
};

window.dispatchEvent(new CustomEvent('helium-epub-ready'));
window.HeliumAndroid?.onReady();
