package local.clilauncher;

interface IShell {
    void destroy() = 16777114; // the number Shizuku uses to end the service
    String run(in String[] command) = 1;
    byte[] read(String path, long from, int most) = 2;
}
