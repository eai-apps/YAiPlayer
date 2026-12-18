import { app } from 'electron';
import { getElectronUserDataPath } from '@iptvnator/shared/database';
import { migrateLegacyDataRoot } from '@iptvnator/shared/database/path-utils';
import { selectLegacyProfile } from './legacy-profile';
import { activateSourceServerProfile } from './source-server-config';

// Before anything reads the data folder: ~/.iptvnator → ~/.yaiplayer (copy, old kept).
migrateLegacyDataRoot((line) => console.log(`[yai] ${line}`));
activateSourceServerProfile();

const override = getElectronUserDataPath();
const current = override ?? app.getPath('userData');
const legacy = selectLegacyProfile(
    process.env.IPTVNATOR_E2E_DATA_DIR?.trim() || app.getPath('appData'),
    current
);
if (legacy || override) app.setPath('userData', legacy ?? current);
