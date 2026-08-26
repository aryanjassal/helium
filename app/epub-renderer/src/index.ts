import type { HeliumAndroidBridge, HeliumReaderBridge } from "./types";

import { parseCoverForAndroid, parseCoverFromUrl } from "./cover";
import { parseMetadata, parseMetadataForAndroid, parseMetadataFromUrl } from "./metadata";
import {
  closeBook,
  nextPage,
  openBook,
  previousPage,
  resizeReader,
} from "./reader";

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
      closeBook: typeof closeBook;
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
  closeBook,
};

window.dispatchEvent(new CustomEvent("helium-epub-ready"));
window.HeliumAndroid?.onReady();
