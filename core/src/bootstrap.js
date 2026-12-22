(() => {
    const config = {};
    const field = /"(INNERTUBE_CLIENT_VERSION|INNERTUBE_CONTEXT_CLIENT_VERSION|VISITOR_DATA)"\s*:\s*("(?:[^"\\]|\\.){1,1024}")/g;
    for (const [, key, literal] of page.matchAll(field)) {
        const name = key === "VISITOR_DATA" ? "visitor" : "version";
        if (!config[name]) config[name] = JSON.parse(literal);
        if (config.version && config.visitor) break;
    }
    return JSON.stringify(config);
})()
