import { app } from 'electron';
import { getElectronUserDataPath } from '@iptvnator/shared/database';
import {
    getIptvnatorDataRoot,
    migrateLegacyDataRoot,
    renameLegacyDatabaseFile,
} from '@iptvnator/shared/database/path-utils';
import { selectLegacyProfile } from './legacy-profile';
import { activateSourceServerProfile } from './source-server-config';

// Before anything reads the data folder: ~/.iptvnator → ~/.yaiplayer (copy, old kept).
migrateLegacyDataRoot((line) => console.log(`[yai] ${line}`));
activateSourceServerProfile();
// iptvnator.db → yaiplayer.db (same folder, only a rename); never in the old read-only folder.
if (!/[\\/]\.iptvnator$/.test(getIptvnatorDataRoot())) {
    renameLegacyDatabaseFile((line) => console.log(`[yai] ${line}`));
}

const override = getElectronUserDataPath();
const current = override ?? app.getPath('userData');
const legacy = selectLegacyProfile(
    process.env.IPTVNATOR_E2E_DATA_DIR?.trim() || app.getPath('appData'),
    current
);
if (legacy || override) app.setPath('userData', legacy ?? current);
