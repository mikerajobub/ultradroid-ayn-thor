// Where the boot video's still frames live. tools/splash_assets.py cuts them from the game's own files.
namespace ThorCompanion
{
    static class BootVideo
    {
        public const string Folder = "/sdcard/MelonLoader/com.aarongamingdev.ULTRAKILLF/Mods/splash";
        public const int Rate = 15, Frames = 240;

        public static string Frame(int index) => $"{Folder}/f{index:D3}.jpg";
    }
}