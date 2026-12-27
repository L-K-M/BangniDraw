# The .rpm carries the files of the .deb. scripts/build-rpm.sh passes their
# directory as payload and the version as deb_version; rpmbuild adds the
# libraries the bundled runtime and Skia link.
Name:           bangnidraw
Version:        %{deb_version}
Release:        1
Summary:        Layered raster painting
License:        Unlicense AND Apache-2.0 AND BSD-3-Clause AND CC-BY-NC-4.0 AND (GPL-2.0-only WITH Classpath-exception-2.0)
URL:            https://github.com/L-K-M/BangniDraw
# Loaded at run time for the painting surface, so rpmbuild cannot see them.
Requires:       libEGL.so.1()(64bit)
Requires:       libGLESv2.so.2()(64bit)

%description
Paint with layers, pigment-like color mixing and natural brushes. The desktop
app draws with OpenGL ES from Mesa or your graphics driver and brings its own
Java runtime.

%install
mkdir -p %{buildroot}%{_bindir} %{buildroot}%{_datadir}/applications
cp -a %{payload}/. %{buildroot}/
# The .deb registers its menu entry from an installation script and has no
# command on the PATH. Here both are packaged files, with plain names instead
# of the app's display name.
cp -p %{buildroot}/opt/bangnidraw/lib/bangnidraw-*.desktop %{buildroot}%{_datadir}/applications/bangnidraw.desktop
launcher=$(basename %{buildroot}/opt/bangnidraw/bin/*)
ln -s "/opt/bangnidraw/bin/$launcher" %{buildroot}%{_bindir}/bangnidraw

%files
%{_bindir}/bangnidraw
%{_datadir}/applications/bangnidraw.desktop
/opt/bangnidraw
%license /opt/bangnidraw/share/doc/copyright
