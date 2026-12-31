import { showTitleLabel } from './show-title';

describe('showTitleLabel', () => {
    it('drops service marks and adds the year', () => {
        expect(showTitleLabel('Гарри Поттер [02 из 08] [ua] [ru]', '2026')).toBe(
            'Гарри Поттер (2026)'
        );
        expect(showTitleLabel('Show / Шоу [S02] [4K] [EN]', '')).toBe(
            'Show / Шоу [4K] [EN]'
        );
        expect(showTitleLabel('Show (2024)', '2024-01-02')).toBe('Show (2024)');
        expect(showTitleLabel('[ru]', 0)).toBe('[ru]');
    });
});
