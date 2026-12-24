import { readFileSync } from 'fs';
import { join } from 'path';
import {
    RELEASE_NOTES,
    RELEASE_NOTES_VERSION,
    releaseNotesFor,
} from './release-notes';

const root = join(__dirname, '../../../../..');
const read = (file: string) => readFileSync(join(root, file), 'utf-8');

describe('release notes', () => {
    it('are rewritten for every version', () => {
        expect(RELEASE_NOTES_VERSION).toBe(
            JSON.parse(read('package.json')).version
        );
        expect(RELEASE_NOTES).toBe(read('release-notes.md'));
    });

    it('hides the other system’s lines', () => {
        const notes = 'A\n- macOS: m\n- Windows: w';
        expect(releaseNotesFor(notes, 'win32')).toBe('A\n- Windows: w');
        expect(releaseNotesFor(notes, 'darwin')).toBe('A\n- macOS: m');
    });
});
