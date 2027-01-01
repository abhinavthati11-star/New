package com.gameturbo.launcher;

interface IShellService {
    void destroy() = 16777114;
    String runCommand(String command) = 0;
}
