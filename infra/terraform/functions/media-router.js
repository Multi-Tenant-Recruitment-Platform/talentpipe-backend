// CloudFront Function, viewer request, /media/* (the media bucket).
//
// Only logos, cover images and profile photos are public. Anything else, CVs
// above all, gets a 404 here without S3 being asked; the bucket policy refuses
// them too. Active HTML/script extensions are blocked here immediately, and
// CloudFront adds Content-Security-Policy: sandbox; default-src 'none' so even
// legacy .svg logos cannot execute scripts pending Phase 3 asset cleanup.
var PUBLIC_KEY = /^\/(tenant\/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\/(logo|cover)|candidate\/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\/photos)\/[^\/.]+\.(png|jpe?g|webp|svg)$/i;

function handler(event) {
    var request = event.request;
    var key = request.uri.substring('/media'.length);

    if (!PUBLIC_KEY.test(key)) {
        return {
            statusCode: 404,
            statusDescription: 'Not Found'
        };
    }
    request.uri = key;
    return request;
}
