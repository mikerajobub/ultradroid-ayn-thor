// One pixel-art marker per enemy type. The higher the threat, the bigger and busier the marker:
// fodder 3x3, standard 5x5, heavy 7x7, supreme 9x9. Bosses show the skull whatever their type.
using Il2Cpp;

namespace ThorCompanion
{
    static class EnemySprites
    {
        public const int Skull = -1;
        public const int Unknown = -2;

        public static string[] For(int type) => type == Skull ? Art("..#####..|.#######.|#########|#..###..#|#..###..#|####.####|.#######.|..#.#.#..|..#.#.#..") : type switch
        {
            // fodder
            (int)EnemyType.Filth => Art("###|###|###"),
            (int)EnemyType.Stray => Art(".#.|###|.#."),
            (int)EnemyType.Schism => Art("##.|#.#|.##"),
            (int)EnemyType.Soldier => Art("###|#.#|###"),
            (int)EnemyType.Puppet => Art("#.#|.#.|#.#"),

            // standard
            (int)EnemyType.Drone => Art(".###.|#...#|#.#.#|#...#|.###."),
            (int)EnemyType.Streetcleaner => Art("..#..|..##.|.###.|##.##|.###."),
            (int)EnemyType.Virtue => Art(".###.|#...#|.###.|..#..|..#.."),
            (int)EnemyType.Stalker => Art("#...#|.#.#.|..#..|.###.|#.#.#"),
            (int)EnemyType.Idol => Art("..#..|.###.|##.##|.###.|..#.."),
            (int)EnemyType.Turret => Art("..#..|..#..|.###.|#.#.#|#...#"),
            (int)EnemyType.Mannequin => Art("..#..|#####|..#..|.#.#.|#...#"),
            (int)EnemyType.Providence => Art("#.#.#|.###.|##.##|.###.|#.#.#"),
            (int)EnemyType.Deathcatcher => Art("#####|.#.#.|..#..|.#.#.|#####"),
            (int)EnemyType.CancerousRodent => Art("#...#|##.##|#####|#.#.#|.###."),
            (int)EnemyType.VeryCancerousRodent => Art("#.#.#|#####|#.#.#|#####|.#.#."),

            // heavy
            (int)EnemyType.MaliciousFace => Art("..###..|.#####.|##.#.##|#######|##...##|.##.##.|..###.."),
            (int)EnemyType.Cerberus => Art("#.....#|##...##|#######|#.###.#|#######|.#.#.#.|.#####."),
            (int)EnemyType.Swordsmachine => Art("......#|.....##|....##.|#..##..|.###...|.##....|#..#..."),
            (int)EnemyType.Mindflayer => Art("..###..|.#.#.#.|.#####.|..###..|.#.#.#.|#..#..#|#..#..#"),
            (int)EnemyType.HideousMass => Art("...#...|..###..|.#####.|##.#.##|#######|#.###.#|#.....#"),
            (int)EnemyType.Gutterman => Art("..###..|..#.#..|#######|#.###.#|#.###.#|..#.#..|.##.##."),
            (int)EnemyType.Guttertank => Art("#####..|..##...|.######|#######|#######|.#.#.#.|#.#.#.#"),
            (int)EnemyType.Ferryman => Art("#..#...|#.###..|##.#.#.|#..#..#|#.###..|#.#.#..|#.#.#.."),
            (int)EnemyType.Mandalore => Art("#..#..#|.#.#.#.|..###..|###.###|..###..|.#.#.#.|#..#..#"),
            (int)EnemyType.Wicked => Art("..###..|.#...#.|#.#.#.#|#.....#|#.###.#|#.#.#.#|#.#.#.#"),
            (int)EnemyType.BigJohnator => Art("#######|#.....#|#.###.#|#.#.#.#|#.###.#|#.....#|#######"),

            // supreme
            (int)EnemyType.V2 => Art("#.......#|##.....##|.##.#.##.|..#####..|...#.#...|..#####..|.##.#.##.|##.....##|#.......#"),
            (int)EnemyType.V2Second => Art("#.#...#.#|##.#.#.##|.##.#.##.|#.#####.#|##.#.#.##|#.#####.#|.##.#.##.|##.#.#.##|#.#...#.#"),
            (int)EnemyType.Gabriel => Art("...###...|#..#.#..#|##.###.##|#########|##.###.##|#..###..#|...#.#...|..##.##..|..#...#.."),
            (int)EnemyType.GabrielSecond => Art("#..###..#|##.#.#.##|#########|#########|##.###.##|##.###.##|#..#.#..#|..##.##..|.##...##."),
            (int)EnemyType.Minos => Art("#..#.#..#|#########|.#######.|.#..#..#.|.#######.|..##.##..|..#####..|...###...|....#...."),
            (int)EnemyType.MinosPrime => Art("##.....##|#.#####.#|#########|..#.#.#..|#########|##.###.##|#..###..#|..##.##..|.##...##."),
            (int)EnemyType.Sisyphus => Art("...###...|..#####..|.#######.|..#####..|#..###..#|#########|...#.#...|..##.##..|..##.##.."),
            (int)EnemyType.SisyphusPrime => Art("#.#.#.#.#|#########|#.#####.#|..#.#.#..|..#####..|###.#.###|#..###..#|..##.##..|.###.###."),
            (int)EnemyType.Minotaur => Art("#.......#|##.....##|###...###|.#######.|..#.#.#..|..#####..|...#.#...|...###...|....#...."),
            (int)EnemyType.Centaur => Art("....#....|...###...|..##.##..|...###...|....#....|#########|#.#####.#|#.#...#.#|#.#...#.#"),
            (int)EnemyType.Power => Art("....#....|#..###..#|#.#.#.#.#|#..###..#|###.#.###|#..###..#|...###...|...#.#...|...#.#..."),
            (int)EnemyType.MirrorReaper => Art(".#####...|##...##..|#.....##.|.......#.|..###..#.|.#.#.#.#.|..###..#.|..#.#..#.|.#...#.#."),
            (int)EnemyType.Leviathan => Art("..#####..|.##...##.|##.###.##|#..#.#..#|...###..#|..##...##|.##...##.|.##.###..|..###...."),
            (int)EnemyType.FleshPrison => Art("#########|#.......#|#.#####.#|#.#...#.#|#.#.#.#.#|#.#...#.#|#.#####.#|#.......#|#########"),
            (int)EnemyType.FleshPanopticon => Art("#########|#...#...#|#..###..#|#.##.##.#|###.#.###|#.##.##.#|#..###..#|#...#...#|#########"),
            (int)EnemyType.Geryon => Art("#...#...#|##..#..##|.##.#.##.|..#####..|#########|..#####..|.##.#.##.|##..#..##|#...#...#"),

            _ => Art("..#..|.###.|#####|.###.|..#.."),
        };

        static string[] Art(string rows) => rows.Split('|');
    }
}