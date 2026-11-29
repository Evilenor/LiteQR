# ZXing core is plain Java with no reflection, so R8 can shrink it to the QR reader/writer
# classes we call directly. No keep rules are needed.
