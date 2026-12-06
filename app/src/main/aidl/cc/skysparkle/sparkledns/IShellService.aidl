package cc.skysparkle.sparkledns;

// Runs inside the Shizuku process, with shell rights
interface IShellService {
    // Called by Shizuku when the service is unbound; the code is fixed by Shizuku
    void destroy() = 16777114;

    // Runs a command with sh -c; the first line of the result is the exit code, then the output
    String run(String command) = 1;
}
