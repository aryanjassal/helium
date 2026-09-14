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
  setPageAnimation,
  commitCurl,
  cancelCurl,
  prepareStagingPage,
  prepareBitmapPage,
  prepareCurrentBitmapPage,
  prepareAdjacentBitmapPage,
  prepareBitmapLocation,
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
      setPageAnimation: typeof setPageAnimation;
      commitCurl: typeof commitCurl;
      cancelCurl: typeof cancelCurl;
      prepareStagingPage: typeof prepareStagingPage;
      prepareBitmapPage: typeof prepareBitmapPage;
      prepareCurrentBitmapPage: typeof prepareCurrentBitmapPage;
      prepareAdjacentBitmapPage: typeof prepareAdjacentBitmapPage;
      prepareBitmapLocation: typeof prepareBitmapLocation;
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
  setPageAnimation,
  commitCurl,
  cancelCurl,
  prepareStagingPage,
  prepareBitmapPage,
  prepareCurrentBitmapPage,
  prepareAdjacentBitmapPage,
  prepareBitmapLocation,
  closeBook,
};

window.dispatchEvent(new CustomEvent('helium-epub-ready'));
window.HeliumAndroid?.onReady();
