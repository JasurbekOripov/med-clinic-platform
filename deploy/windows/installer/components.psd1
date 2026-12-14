# Third-party parts bundled into the Clinic Server installer. Every download is checked against Sha256 before use.
# Update: change Version/Url, put the new checksum in Sha256 (an empty Sha256 makes build.ps1 stop and print it).
# Plain ASCII on purpose (Windows PowerShell 5.1).
@{
    # Eclipse Temurin JRE 21 (GPLv2 with Classpath Exception). Checksum published by Adoptium next to the file (.sha256.txt).
    Jre = @{
        Version = '21.0.12+8'
        Url     = 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.12%2B8/OpenJDK21U-jre_x64_windows_hotspot_21.0.12_8.zip'
        Sha256  = 'b8aa18fef5edb69bee8618f99677d66d0873d22cb40d974c15ac9ffcdecf73ba'
    }
    # PostgreSQL 17 Windows x64 binaries (PostgreSQL License), built by EnterpriseDB. Keep the major version (17) in step
    # with deploy/local and the Testcontainers image: the installer refuses to change the major version of an existing
    # database. EDB publishes no checksum: the value below was pinned from the first verified download.
    Postgres = @{
        Version = '17.11'
        Url     = 'https://get.enterprisedb.com/postgresql/postgresql-17.11-1-windows-x64-binaries.zip'
        Sha256  = '6eabdf00d2893713b75db4336a23c3fdf505f056e217ec6e2e95d901750cfea3'
    }
    # WinSW 2.12.0 (MIT): runs the Java application as a Windows service.
    WinSW = @{
        Version = '2.12.0'
        Url     = 'https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe'
        Sha256  = '05b82d46ad331cc16bdc00de5c6332c1ef818df8ceefcd49c726553209b3a0da'
    }
}
